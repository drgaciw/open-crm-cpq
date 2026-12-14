package com.opencrm.crm.fact;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.api.ContactSuppressionPort;
import com.opencrm.crm.fields.AgentFieldValueGuard;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * ProposeFact, the subject proposals list, and accept / dismiss (ADR-028).
 * The score is computed here. Request bodies have no score field.
 * <p>
 * Tenant is the verified JWT {@code tid} ({@link FactTenantResolver}), never a free-form
 * query value alone. Subject ownership is checked before load/mutate.
 * A tenant-wide inbox is not this slice: list is per subject.
 * Accept and dismiss always notify {@link FactDecisionAudit}, including while the
 * logging adapter stands in for the BC-20-01 audit trail.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class FactLedgerService {

    private static final Pattern FIELD_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,127}");
    private static final Pattern METHOD = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");
    private static final int MAX_EVIDENCE = 20;

    private final CrmFactRepository factRepository;
    private final RecordFieldAccess recordFields;
    private final EvidenceWeights weights;
    private final FactDecisionAudit decisionAudit;
    private final CurrentActor currentActor;
    private final Clock clock;
    private ContactSuppressionPort suppressionPort;

    @Autowired(required = false)
    void attachSuppressionPort(ContactSuppressionPort suppressionPort) {
        this.suppressionPort = suppressionPort;
    }

    public FactResponse propose(
            FactSubjectType subjectType,
            long subjectId,
            String requestedTenant,
            ProposeFactRequest request) {
        String tenant = FactTenantResolver.requireTenant(requestedTenant);
        String actorId = AgentFieldValueGuard.actorId(currentActor);
        Prepared proposal = prepare(request);
        assertProposalNotSuppressed(tenant, subjectType, proposal.fieldKey(), proposal.value());
        recordFields.requireSubject(subjectType, subjectId, tenant);
        String subject = Long.toString(subjectId);
        List<CrmFact> currentFacts = factRepository.findCurrent(tenant, subjectType, subject, proposal.fieldKey());
        Optional<ColumnState> currentColumn = recordFields.read(subjectType, subjectId, proposal.fieldKey(), tenant);
        boolean humanOwns = humanOwns(currentFacts, currentColumn);
        boolean ownershipConflict = conflictsWithVerifiedOrHumanOwnership(
                proposal.fieldKey(), proposal.value(), currentFacts, currentColumn);
        boolean effectiveContradicting = proposal.contradicting() || ownershipConflict;
        Prepared effectiveProposal = effectiveContradicting == proposal.contradicting()
                ? proposal
                : proposal.withContradicting(true);
        FactPrincipalKind principal = principal();
        FactDisposition disposition = FactDispositionDecider.decide(
                effectiveProposal.score(),
                effectiveProposal.primary(),
                effectiveProposal.sensitive(),
                effectiveProposal.contradicting(),
                principal,
                humanOwns);
        if (!disposition.stored()) {
            return preview(tenant, subjectType, subject, effectiveProposal, disposition);
        }
        Instant now = clock.instant();
        supersedeOpen(currentFacts, disposition.status(), now);
        CrmFact fact = newFact(tenant, subjectType, subject, effectiveProposal, disposition, principal, now);
        if (disposition.status() == FactStatus.APPLIED) {
            fact.setDecidedBy(actorId);
            fact.setDecidedAt(now);
        }
        CrmFact saved = factRepository.save(fact);
        boolean appliedToRecord = false;
        if (disposition.writeRecord()) {
            appliedToRecord = recordFields.write(
                    subjectType, subjectId, effectiveProposal.fieldKey(), effectiveProposal.value(), tenant);
        }
        if (saved.getStatus() == FactStatus.APPLIED) {
            audit(saved, actorId, now);
        }
        return toResponse(saved, appliedToRecord, disposition.humanProtected());
    }

    @Transactional(readOnly = true)
    public List<FactResponse> listProposals(FactSubjectType subjectType, long subjectId, String requestedTenant) {
        String tenant = FactTenantResolver.requireTenant(requestedTenant);
        recordFields.requireSubject(subjectType, subjectId, tenant);
        return factRepository.findInbox(tenant, subjectType, Long.toString(subjectId), FactStatus.inbox())
                .stream()
                .sorted(Comparator.comparing((CrmFact crmFact) -> crmFact.getObservedAt(), Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(crmFact -> crmFact.getId(), Comparator.nullsLast(Comparator.reverseOrder())))
                .map(fact -> toResponse(fact, false, false))
                .toList();
    }

    /**
     * DRG-512 tenant-wide proposals inbox listing with optional {@code subjectTypeFilter} and {@code statusFilter}.
     * Strictly limited to inbox statuses ({@link FactStatus#PROPOSED} and {@link FactStatus#UNRESOLVED});
     * {@link FactStatus#PROVENANCE} ({@code POSSIBLE}) is never surfaced in the inbox.
     */
    public List<FactResponse> listTenantProposals(
            String verifiedTenant,
            FactSubjectType subjectTypeFilter,
            FactStatus statusFilter) {
        if (verifiedTenant == null || verifiedTenant.isBlank()) {
            throw new BusinessException("Verified tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        String tenant = verifiedTenant.strip();
        List<FactStatus> statuses;
        if (statusFilter == null) {
            statuses = FactStatus.inbox();
        } else if (statusFilter.shownInInbox()) {
            statuses = List.of(statusFilter);
        } else {
            throw new BusinessException(
                    "Inbox filter only accepts PROPOSED or UNRESOLVED status",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "FACT_INBOX_STATUS_INVALID");
        }
        List<CrmFact> rows = subjectTypeFilter == null
                ? factRepository.findTenantInbox(tenant, statuses)
                : factRepository.findTenantInboxBySubjectType(tenant, subjectTypeFilter, statuses);
        return rows.stream()
                .sorted(Comparator.comparing(CrmFact::getObservedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(CrmFact::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(fact -> toResponse(fact, false, false))
                .toList();
    }

    public FactResponse accept(FactSubjectType subjectType, long subjectId, long factId, String tenant) {
        return decide(subjectType, subjectId, factId, tenant, true);
    }

    public FactResponse dismiss(FactSubjectType subjectType, long subjectId, long factId, String tenant) {
        return decide(subjectType, subjectId, factId, tenant, false);
    }

    private FactResponse decide(
            FactSubjectType subjectType,
            long subjectId,
            long factId,
            String requestedTenant,
            boolean accept) {
        String tenant = FactTenantResolver.requireTenant(requestedTenant);
        AgentFieldValueGuard.requireHumanWriter(currentActor);
        String actorId = AgentFieldValueGuard.actorId(currentActor);
        recordFields.requireSubject(subjectType, subjectId, tenant);
        CrmFact fact = requireFact(subjectType, subjectId, factId, tenant);
        requireDecidable(fact.getStatus());
        if (accept && StandardFactFields.reparent(subjectType, fact.getFieldKey())) {
            throw new BusinessException(
                    "Re-parenting is not applied from the fact ledger. Account hierarchy owns that column.",
                    HttpStatus.CONFLICT,
                    "FACT_REPARENT_UNAVAILABLE");
        }
        Instant now = clock.instant();
        boolean appliedToRecord = false;
        if (accept) {
            appliedToRecord = recordFields.write(
                    subjectType, subjectId, fact.getFieldKey(), fact.getFactValue(), tenant);
            supersedeOthers(tenant, subjectType, fact, now);
            fact.setStatus(FactStatus.APPLIED);
            fact.setWriterKind(WriterKind.HUMAN);
        } else {
            fact.setStatus(FactStatus.DISMISSED);
        }
        fact.setDecidedBy(actorId);
        fact.setDecidedAt(now);
        fact.setSupersededAt(null);
        CrmFact saved = factRepository.save(fact);
        audit(saved, actorId, now);
        return toResponse(saved, appliedToRecord, false);
    }

    private void supersedeOpen(List<CrmFact> current, FactStatus incoming, Instant now) {
        for (CrmFact existing : current) {
            boolean replaceApplied = incoming == FactStatus.APPLIED && existing.getStatus() == FactStatus.APPLIED;
            boolean replaceOpen = existing.getStatus().shownInInbox() || existing.getStatus() == FactStatus.PROVENANCE;
            if (replaceApplied || replaceOpen) {
                existing.setStatus(FactStatus.SUPERSEDED);
                existing.setSupersededAt(now);
            }
        }
    }

    private void supersedeOthers(String tenant, FactSubjectType subjectType, CrmFact kept, Instant now) {
        for (CrmFact other : factRepository.findCurrent(tenant, subjectType, kept.getSubjectId(), kept.getFieldKey())) {
            if (other.getId().equals(kept.getId())) {
                continue;
            }
            if (other.getStatus() == FactStatus.APPLIED
                    || other.getStatus().shownInInbox()
                    || other.getStatus() == FactStatus.PROVENANCE) {
                other.setStatus(FactStatus.SUPERSEDED);
                other.setSupersededAt(now);
            }
        }
    }

    private boolean humanOwns(List<CrmFact> currentFacts, Optional<ColumnState> currentColumn) {
        for (CrmFact current : currentFacts) {
            if (current.getStatus() == FactStatus.APPLIED && current.getWriterKind() == WriterKind.HUMAN) {
                return true;
            }
        }
        return currentColumn
                .filter(column -> column.value() != null && !column.value().isBlank())
                .map(column -> !serviceActor(column.lastWriter()))
                .orElse(false);
    }

    /**
     * DRG-513 A4.2: any proposal on a verified ownership or identity-link field whose value conflicts with
     * an existing verified-applied fact or human-entered record column enters steward hold ({@code UNRESOLVED})
     * without auto-apply, auto-merge, or leaking the existing human-entered PII value in responses.
     */
    private boolean conflictsWithVerifiedOrHumanOwnership(
            String fieldKey,
            String incomingValue,
            List<CrmFact> currentFacts,
            Optional<ColumnState> currentColumn) {
        if (!StandardFactFields.ownershipOrIdentity(fieldKey)) {
            return false;
        }
        String normalizedIncoming = incomingValue.trim();
        for (CrmFact current : currentFacts) {
            if (current.getStatus() == FactStatus.APPLIED
                    && current.getFactValue() != null
                    && !current.getFactValue().isBlank()
                    && !current.getFactValue().trim().equalsIgnoreCase(normalizedIncoming)) {
                return true;
            }
        }
        return currentColumn
                .filter(column -> column.value() != null && !column.value().isBlank())
                .filter(column -> !serviceActor(column.lastWriter()))
                .map(column -> !column.value().trim().equalsIgnoreCase(normalizedIncoming))
                .orElse(false);
    }

    private static boolean serviceActor(String actor) {
        return actor != null && actor.startsWith(Caller.SERVICE_PREFIX);
    }

    private FactPrincipalKind principal() {
        return currentActor.caller()
                .map(caller -> switch (caller) {
                    case Caller.Service _ -> FactPrincipalKind.AGENT;
                    case Caller.User _ -> FactPrincipalKind.HUMAN;
                })
                .orElse(FactPrincipalKind.HUMAN);
    }

    private CrmFact requireFact(FactSubjectType subjectType, long subjectId, long factId, String tenant) {
        CrmFact fact = factRepository.findActiveById(factId)
                .orElseThrow(() -> new ResourceNotFoundException("Fact", factId));
        if (!tenant.equals(fact.getTenantId())
                || fact.getSubjectType() != subjectType
                || !Long.toString(subjectId).equals(fact.getSubjectId())) {
            throw new ResourceNotFoundException("Fact", factId);
        }
        return fact;
    }

    private static void requireDecidable(FactStatus status) {
        switch (status) {
            case PROPOSED, UNRESOLVED -> {
                // A human can accept or dismiss these.
            }
            case APPLIED, DISMISSED, SUPERSEDED, PROVENANCE -> throw new BusinessException(
                    "This fact cannot be accepted or dismissed",
                    HttpStatus.CONFLICT,
                    "FACT_NOT_DECIDABLE");
        }
    }

    private Prepared prepare(ProposeFactRequest request) {
        if (request == null) {
            throw new BusinessException("Fact proposal is required", HttpStatus.BAD_REQUEST, "FACT_REQUIRED");
        }
        String fieldKey = required(request.getFieldKey(), "fieldKey");
        if (!FIELD_KEY.matcher(fieldKey).matches()) {
            throw new BusinessException(
                    "fieldKey must start with a letter and use letters, digits, or underscores",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "FACT_FIELD_KEY");
        }
        String value = required(request.getValue(), "value");
        if (value.length() > 4000) {
            throw new BusinessException("value is too long", HttpStatus.UNPROCESSABLE_CONTENT, "FACT_VALUE");
        }
        String method = required(request.getMethod(), "method");
        if (!METHOD.matcher(method).matches()) {
            throw new BusinessException("method must be a short token", HttpStatus.UNPROCESSABLE_CONTENT, "FACT_METHOD");
        }
        if (request.getEvidence() == null || request.getEvidence().isEmpty()) {
            throw new BusinessException(
                    "At least one evidence item is required",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "FACT_EVIDENCE_REQUIRED");
        }
        if (request.getEvidence().size() > MAX_EVIDENCE) {
            throw new BusinessException("Too many evidence items", HttpStatus.UNPROCESSABLE_CONTENT, "FACT_EVIDENCE_LIMIT");
        }
        List<ScoredEvidence> evidence = new ArrayList<>();
        boolean contradicting = false;
        boolean primary = false;
        for (EvidenceRequest item : request.getEvidence()) {
            if (item == null || item.getKind() == null) {
                throw new BusinessException("Evidence kind is required", HttpStatus.UNPROCESSABLE_CONTENT, "FACT_EVIDENCE_KIND");
            }
            String url = blankToNull(item.getUrl());
            requireUrl(url);
            String asserted = blankToNull(item.getAssertedValue());
            if (asserted != null && !asserted.equals(value)) {
                contradicting = true;
            }
            if (weights.primary(item.getKind())) {
                primary = true;
            }
            evidence.add(new ScoredEvidence(
                    item.getKind(),
                    weights.weight(item.getKind()),
                    url,
                    item.getObservedAt(),
                    asserted,
                    blankToNull(item.resolvedObservationKey())));
        }
        BigDecimal score = FactScoreCalculator.scoreDeduplicated(evidence.stream()
                .map(item -> new FactScoreCalculator.WeightedObservation(item.primaryObservationKey(), item.weight()))
                .toList());
        Instant observedAt = evidence.stream()
                .map(scoredEvidence -> scoredEvidence.observedAt())
                .filter(instant -> instant != null)
                .max(Comparator.naturalOrder())
                .orElseGet(clock::instant);
        return new Prepared(
                fieldKey,
                value,
                method,
                evidence,
                score,
                primary,
                StandardFactFields.sensitive(fieldKey),
                contradicting,
                observedAt);
    }

    private CrmFact newFact(
            String tenant,
            FactSubjectType subjectType,
            String subjectId,
            Prepared proposal,
            FactDisposition disposition,
            FactPrincipalKind principal,
            Instant now) {
        CrmFact fact = new CrmFact();
        fact.setTenantId(tenant);
        fact.setSubjectType(subjectType);
        fact.setSubjectId(subjectId);
        fact.setFieldKey(proposal.fieldKey());
        fact.setFactValue(proposal.value());
        fact.setScore(proposal.score());
        fact.setBand(disposition.band());
        fact.setMethod(proposal.method());
        fact.setStatus(disposition.status());
        fact.setWeightCatalogVersion(weights.version());
        fact.setWriterKind(switch (principal) {
            case AGENT -> WriterKind.AGENT;
            case HUMAN -> WriterKind.HUMAN;
        });
        fact.setSensitive(proposal.sensitive());
        fact.setContradicting(proposal.contradicting());
        fact.setObservedAt(proposal.observedAt() == null ? now : proposal.observedAt());
        int order = 0;
        for (ScoredEvidence item : proposal.evidence()) {
            CrmFactEvidence row = new CrmFactEvidence();
            row.setKind(item.kind());
            row.setWeight(item.weight());
            row.setUrl(item.url());
            row.setObservedAt(item.observedAt());
            row.setAssertedValue(item.assertedValue());
            row.setSortOrder(order++);
            fact.addEvidence(row);
        }
        return fact;
    }

    private FactResponse preview(
            String tenant,
            FactSubjectType subjectType,
            String subjectId,
            Prepared proposal,
            FactDisposition disposition) {
        return FactResponse.builder()
                .stored(false)
                .appliedToRecord(false)
                .humanProtected(disposition.humanProtected())
                .tenantId(tenant)
                .subjectType(subjectType)
                .subjectId(subjectId)
                .fieldKey(proposal.fieldKey())
                .value(proposal.value())
                .score(proposal.score())
                .band(disposition.band())
                .status(disposition.status())
                .method(proposal.method())
                .weightCatalogVersion(weights.version())
                .sensitive(proposal.sensitive())
                .contradicting(proposal.contradicting())
                .stewardHold(disposition.status() == FactStatus.UNRESOLVED)
                .observedAt(proposal.observedAt())
                .evidence(proposal.evidence().stream().map(FactLedgerService::toEvidence).toList())
                .build();
    }

    private void audit(CrmFact fact, String actorId, Instant at) {
        decisionAudit.record(new FactAuditEntry(
                fact.getTenantId(),
                fact.getSubjectType(),
                fact.getSubjectId(),
                fact.getId(),
                fact.getFieldKey(),
                fact.getStatus(),
                actorId,
                at));
    }

    private static FactResponse toResponse(CrmFact fact, boolean appliedToRecord, boolean humanProtected) {
        List<FactEvidenceResponse> evidence = fact.getEvidence() == null
                ? List.of()
                : fact.getEvidence().stream()
                .map(item -> FactEvidenceResponse.builder()
                        .kind(item.getKind())
                        .weight(item.getWeight())
                        .url(item.getUrl())
                        .observedAt(item.getObservedAt())
                        .assertedValue(item.getAssertedValue())
                        .build())
                .toList();
        return FactResponse.builder()
                .id(fact.getId())
                .stored(true)
                .appliedToRecord(appliedToRecord)
                .humanProtected(humanProtected)
                .tenantId(fact.getTenantId())
                .subjectType(fact.getSubjectType())
                .subjectId(fact.getSubjectId())
                .fieldKey(fact.getFieldKey())
                .value(fact.getFactValue())
                .score(fact.getScore())
                .band(fact.getBand())
                .status(fact.getStatus())
                .method(fact.getMethod())
                .weightCatalogVersion(fact.getWeightCatalogVersion())
                .writerKind(fact.getWriterKind())
                .sensitive(fact.isSensitive())
                .contradicting(fact.isContradicting())
                .stewardHold(fact.getStatus() == FactStatus.UNRESOLVED)
                .decidedBy(fact.getDecidedBy())
                .decidedAt(fact.getDecidedAt())
                .observedAt(fact.getObservedAt())
                .supersededAt(fact.getSupersededAt())
                .evidence(evidence)
                .build();
    }

    private static FactEvidenceResponse toEvidence(ScoredEvidence item) {
        return FactEvidenceResponse.builder()
                .kind(item.kind())
                .weight(item.weight())
                .url(item.url())
                .observedAt(item.observedAt())
                .assertedValue(item.assertedValue())
                .build();
    }

    private static void requireUrl(String url) {
        if (url == null) {
            return;
        }
        if (url.length() > 2000 || url.chars().anyMatch(Character::isWhitespace)
                || !(url.startsWith("https://") || url.startsWith("http://"))) {
            throw new BusinessException(
                    "Evidence url must be an http or https url",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "FACT_EVIDENCE_URL");
        }
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(name + " is required", HttpStatus.UNPROCESSABLE_CONTENT, "FACT_" + name.toUpperCase());
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private void assertProposalNotSuppressed(
            String tenant,
            FactSubjectType subjectType,
            String fieldKey,
            String value) {
        if (suppressionPort == null || value == null || value.isBlank()) {
            return;
        }
        if (subjectType == FactSubjectType.CONTACT
                && "email".equalsIgnoreCase(fieldKey)
                && suppressionPort.isEmailSuppressed(tenant, value)) {
            throw new BusinessException(
                    "Contact email or domain is on the tenant suppression list",
                    HttpStatus.CONFLICT,
                    "IDENTITY_SUPPRESSED");
        }
        if (subjectType == FactSubjectType.ORGANIZATION
                && ("website_domain".equalsIgnoreCase(fieldKey) || "website".equalsIgnoreCase(fieldKey))
                && suppressionPort.isDomainSuppressed(tenant, value)) {
            throw new BusinessException(
                    "Organization domain is on the tenant suppression list",
                    HttpStatus.CONFLICT,
                    "IDENTITY_SUPPRESSED");
        }
    }

    private record Prepared(
            String fieldKey,
            String value,
            String method,
            List<ScoredEvidence> evidence,
            BigDecimal score,
            boolean primary,
            boolean sensitive,
            boolean contradicting,
            Instant observedAt
    ) {
        Prepared withContradicting(boolean value) {
            return new Prepared(fieldKey, this.value, method, evidence, score, primary, sensitive, value, observedAt);
        }
    }

    private record ScoredEvidence(
            EvidenceKind kind,
            BigDecimal weight,
            String url,
            Instant observedAt,
            String assertedValue,
            String primaryObservationKey
    ) {
    }
}
