package com.opencrm.quote.evidence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.approval.QuoteVisibility;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CapabilityEvidenceBinding;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialAuditStatus;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialDecisionAuditRecord;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ExactReuseKey;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ImmutableAuditTraceView;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MissingEvidenceLink;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MissingLinkType;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.PricingRuleOutcomeLineage;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RecordCommercialDecisionCommand;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RevisionReplayView;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.StoredEvidenceReplayView;
import com.opencrm.quote.quote.QuoteRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DRG-612 (Decision A3.1..A3.4) append-only commercial-decision audit service for pricing-rule outcomes,
 * PolicyDecision lineage, revision-precondition supersession idempotency, offline immutable-ID tracing,
 * and release-identity drift quarantine.
 *
 * <p>Strictly zero mutations to business subjects (quotes/lines), zero live external model calls,
 * and zero edits to {@code PricingAuditLog.java} or {@code QuoteDto.java}.</p>
 */
@Service
public class CommercialDecisionAuditService {

    public static final String RELEASE_DRIFT_DETECTED = "RELEASE_IDENTITY_DRIFT_DETECTED";
    public static final String RELEASE_IDENTITY_NOT_OBSERVED = "RELEASE_IDENTITY_NOT_OBSERVED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";

    private final ObjectProvider<CommercialDecisionAuditRepository> repositoryProvider;
    private final ObjectProvider<QuoteRepository> quoteRepositoryProvider;
    private final Clock clock;

    // Fallback in-memory append-only stores for Docker-less unit tests
    private final Map<String, CommercialDecisionAuditRecord> memByDedupeKey = new ConcurrentHashMap<>();
    private final Map<String, List<CommercialDecisionAuditRecord>> memBySubject = new ConcurrentHashMap<>();
    private final Map<String, CommercialDecisionAuditRecord> memById = new ConcurrentHashMap<>();

    @Autowired
    public CommercialDecisionAuditService(
            ObjectProvider<CommercialDecisionAuditRepository> repositoryProvider,
            ObjectProvider<QuoteRepository> quoteRepositoryProvider) {
        this(repositoryProvider, quoteRepositoryProvider, Clock.systemUTC());
    }

    public CommercialDecisionAuditService(ObjectProvider<CommercialDecisionAuditRepository> repositoryProvider) {
        this(repositoryProvider, null, Clock.systemUTC());
    }

    CommercialDecisionAuditService(ObjectProvider<CommercialDecisionAuditRepository> repositoryProvider, Clock clock) {
        this(repositoryProvider, null, clock);
    }

    CommercialDecisionAuditService(
            ObjectProvider<CommercialDecisionAuditRepository> repositoryProvider,
            ObjectProvider<QuoteRepository> quoteRepositoryProvider,
            Clock clock) {
        this.repositoryProvider = repositoryProvider;
        this.quoteRepositoryProvider = quoteRepositoryProvider;
        this.clock = clock;
    }

    /**
     * Records an append-only commercial-decision audit entry:
     * <ul>
     *   <li><b>A3.2:</b> Idempotently deduplicates on {@code (tenantId, subjectId, businessRevision, evaluationId)}
     *       (recording at most one logical audit row per key) and marks stale out-of-order revisions
     *       ({@code businessRevision < highestObservedRevision}) as {@code SUPERSEDED} without mutating
     *       the active revision or business subject.</li>
     *   <li><b>A3.4:</b> Quarantines any entry whose observed returned release differs from its approved release
     *       ({@code QUARANTINED_RELEASE_DRIFT}, {@code requalificationRequired = true}), retains the exact
     *       returned identity for audit, and NEVER labels an absent/inferred release as observed
     *       ({@code releaseIdentityObserved = false}).</li>
     * </ul>
     */
    public synchronized CommercialDecisionAuditRecord recordDecision(
            String tenantId,
            String actorId,
            RecordCommercialDecisionCommand cmd) {
        String tenant = requireIdentity(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String actor = requireIdentity(actorId, ACTOR_REQUIRED, "Verified principal actor is required");
        if (cmd == null) {
            throw new BusinessException("Commercial decision audit command is required",
                    HttpStatus.BAD_REQUEST, "AUDIT_COMMAND_REQUIRED");
        }
        String subjectType = requireField(cmd.subjectType(), "SUBJECT_TYPE_REQUIRED", "subjectType is required");
        String subjectId = requireField(cmd.subjectId(), "SUBJECT_ID_REQUIRED", "subjectId is required");
        String evalId = requireField(cmd.evaluationId(), "EVALUATION_ID_REQUIRED", "evaluationId is required");
        if (cmd.businessRevision() < 1) {
            throw new BusinessException("businessRevision must be >= 1", HttpStatus.BAD_REQUEST, "INVALID_REVISION");
        }
        if (cmd.capabilityBinding() == null) {
            throw new BusinessException("capabilityBinding is required", HttpStatus.BAD_REQUEST, "CAPABILITY_BINDING_REQUIRED");
        }
        if (cmd.effectiveTime() == null) {
            throw new BusinessException("effectiveTime is required", HttpStatus.BAD_REQUEST, "EFFECTIVE_TIME_REQUIRED");
        }
        requireQuoteSubjectType(subjectType);
        requireVisibleQuoteSubject(subjectType, subjectId);

        // A3.2: Idempotent deduplication on (tenantId, subjectId, businessRevision, evaluationId)
        Optional<CommercialDecisionAuditRecord> duplicate = findByDedupeKey(tenant, subjectId, cmd.businessRevision(), evalId);
        if (duplicate.isPresent()) {
            CommercialDecisionAuditRecord stored = duplicate.get();
            requireVisibleQuoteSubject(stored.subjectType(), stored.subjectId());
            return asDuplicate(stored);
        }

        // A3.4: Normalize release-identity observation truth (never label an absent/inferred release as observed!)
        CapabilityEvidenceBinding rawCap = cmd.capabilityBinding();
        String observedRelease = isBlank(rawCap.observedReleaseId()) ? null : rawCap.observedReleaseId().strip();
        boolean trulyObserved = observedRelease != null && rawCap.releaseIdentityObserved();
        String approvedRelease = isBlank(rawCap.approvedReleaseId()) ? null : rawCap.approvedReleaseId().strip();

        CapabilityEvidenceBinding normalizedCap = new CapabilityEvidenceBinding(
                requireField(rawCap.capabilityProfileVersion(), "CAPABILITY_PROFILE_REQUIRED", "capabilityProfileVersion is required"),
                requireField(rawCap.transport(), "TRANSPORT_REQUIRED", "transport is required"),
                requireField(rawCap.accountTier(), "ACCOUNT_TIER_REQUIRED", "accountTier is required"),
                requireField(rawCap.requestedModelId(), "REQUESTED_MODEL_REQUIRED", "requestedModelId is required"),
                isBlank(rawCap.returnedModelId()) ? null : rawCap.returnedModelId().strip(),
                approvedRelease,
                observedRelease,
                trulyObserved,
                requireField(rawCap.canonicalEvidenceDigest(), "EVIDENCE_DIGEST_REQUIRED", "canonicalEvidenceDigest is required"),
                rawCap.mediaEvidence());

        boolean releaseDrift = false;
        String quarantineReason = null;
        if (approvedRelease == null || !trulyObserved) {
            releaseDrift = true;
            quarantineReason = RELEASE_IDENTITY_NOT_OBSERVED
                    + ": approved=" + (approvedRelease == null ? "<unapproved>" : approvedRelease)
                    + ", observed=" + (trulyObserved ? observedRelease : "<unobserved>");
        } else if (!approvedRelease.equals(observedRelease)) {
            releaseDrift = true;
            quarantineReason = RELEASE_DRIFT_DETECTED
                    + ": requested=" + normalizedCap.requestedModelId()
                    + ", approved=" + approvedRelease
                    + ", observed=" + observedRelease;
        }

        // A3.2: Check highest already-recorded business revision for this subject
        int highestExistingRev = listBySubject(tenant, subjectId).stream()
                .mapToInt(CommercialDecisionAuditRecord::businessRevision)
                .max()
                .orElse(0);

        CommercialAuditStatus status;
        boolean requalificationRequired = false;
        if (releaseDrift) {
            status = CommercialAuditStatus.QUARANTINED_RELEASE_DRIFT;
            requalificationRequired = true;
        } else if (cmd.businessRevision() < highestExistingRev) {
            status = CommercialAuditStatus.SUPERSEDED;
        } else {
            status = CommercialAuditStatus.ACTIVE;
        }

        CommercialDecisionAuditRecord record = new CommercialDecisionAuditRecord(
                UUID.randomUUID(),
                tenant,
                requireField(cmd.authorizedScope(), "SCOPE_REQUIRED", "authorizedScope is required"),
                subjectType,
                subjectId,
                cmd.businessRevision(),
                requireField(cmd.intent(), "INTENT_REQUIRED", "intent is required"),
                cmd.effectiveTime(),
                requireField(cmd.correlationTraceId(), "CORRELATION_TRACE_REQUIRED", "correlationTraceId is required"),
                requireField(cmd.featureHash(), "FEATURE_HASH_REQUIRED", "featureHash is required"),
                requireField(cmd.rubricVersion(), "RUBRIC_VERSION_REQUIRED", "rubricVersion is required"),
                requireField(cmd.rubricDigest(), "RUBRIC_DIGEST_REQUIRED", "rubricDigest is required"),
                requireField(cmd.evaluatorId(), "EVALUATOR_ID_REQUIRED", "evaluatorId is required"),
                requireField(cmd.calibrationVersion(), "CALIBRATION_VERSION_REQUIRED", "calibrationVersion is required"),
                evalId,
                blankToNull(cmd.advisoryEvaluationId()),
                cmd.pricingLineage(),
                blankToNull(cmd.governanceVerdictId()),
                blankToNull(cmd.authorizationId()),
                blankToNull(cmd.appliedLineId()),
                normalizedCap,
                status,
                requalificationRequired,
                quarantineReason,
                false,
                false,
                actor,
                clock.instant());

        return persistAppendOnly(record);
    }

    /**
     * A3.1 &amp; A3.4: Strict 10-field exact-binding reuse lookup enforcing ZERO cross-subject,
     * cross-version, cross-rubric, or cross-tenant reuse, and refusing quarantined/superseded entries.
     */
    public Optional<CommercialDecisionAuditRecord> findReusableAudit(ExactReuseKey key) {
        if (key == null || isBlank(key.tenantId()) || isBlank(key.subjectId())) {
            return Optional.empty();
        }
        Optional<CommercialDecisionAuditRecord> candidate;
        CommercialDecisionAuditRepository repo = repo();
        if (repo != null) {
            candidate = repo.findByExactReuseKey(key);
        } else {
            candidate = listBySubject(key.tenantId(), key.subjectId()).stream()
                    .filter(r -> r.cacheReusable()
                            && Objects.equals(r.tenantId(), key.tenantId())
                            && Objects.equals(r.authorizedScope(), key.authorizedScope())
                            && Objects.equals(r.subjectId(), key.subjectId())
                            && r.businessRevision() == key.businessRevision()
                            && Objects.equals(r.intent(), key.intent())
                            && Objects.equals(r.effectiveTime(), key.effectiveTime())
                            && Objects.equals(r.featureHash(), key.featureHash())
                            && Objects.equals(r.rubricDigest(), key.rubricDigest())
                            && Objects.equals(r.evaluatorId(), key.evaluatorId())
                            && Objects.equals(r.calibrationVersion(), key.calibrationVersion()))
                    .findFirst();
        }
        if (candidate.isEmpty()) {
            return Optional.empty();
        }
        int highestObserved = listBySubject(key.tenantId(), key.subjectId()).stream()
                .mapToInt(CommercialDecisionAuditRecord::businessRevision)
                .max()
                .orElse(0);
        if (candidate.get().businessRevision() < highestObserved) {
            return Optional.empty();
        }
        return candidate;
    }

    /**
     * A3.2: Returns the single active visible record for a subject (highest non-quarantined business revision).
     */
    public Optional<CommercialDecisionAuditRecord> resolveActiveRecord(String tenantId, String subjectId) {
        requireIdentity(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        return listBySubject(tenantId, subjectId).stream()
                .filter(r -> r.status() == CommercialAuditStatus.ACTIVE && !r.requalificationRequired())
                .max(Comparator.comparingInt(CommercialDecisionAuditRecord::businessRevision)
                        .thenComparing(CommercialDecisionAuditRecord::recordedAt));
    }

    /**
     * A3.3: Strictly offline, read-only immutable-ID audit trace for {@code (tenantId, subjectId, businessRevision)}.
     * Makes ZERO external/model calls, surfaces every missing link explicitly in {@code missingLinks},
     * and NEVER fabricates or infers a replacement verdict.
     */
    public ImmutableAuditTraceView traceByImmutableIds(String tenantId, String subjectId, int businessRevision) {
        String tenant = requireIdentity(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        requireVisibleQuoteSubject("QUOTE", subjectId);
        List<CommercialDecisionAuditRecord> allForSubject = listBySubject(tenant, subjectId);
        List<CommercialDecisionAuditRecord> revRecords = recordsForRevision(tenant, subjectId, businessRevision);

        if (revRecords.isEmpty()) {
            throw new ResourceNotFoundException("CommercialDecisionAudit", subjectId + "@v" + businessRevision);
        }

        CommercialDecisionAuditRecord primary = revRecords.stream()
                .filter(r -> r.status() == CommercialAuditStatus.ACTIVE)
                .findFirst()
                .orElse(revRecords.get(0));

        List<MissingEvidenceLink> missing = missingLinksFor(revRecords);
        CommercialDecisionAuditRecord active = resolveActiveRecord(tenant, subjectId).orElse(null);

        return new ImmutableAuditTraceView(
                tenant,
                primary.subjectType(),
                subjectId,
                businessRevision,
                primary.correlationTraceId(),
                false,
                false,
                List.copyOf(revRecords),
                active,
                List.copyOf(missing),
                missing.isEmpty());
    }

    /**
     * Historical replay of an older revision: returns the stored decisions for that revision exactly,
     * even after a later revision has been recorded. Missing evidence is listed; nothing is inferred.
     */
    public RevisionReplayView replayRevision(String tenantId, String subjectId, int businessRevision) {
        String tenant = requireIdentity(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        requireVisibleQuoteSubject("QUOTE", subjectId);
        if (businessRevision < 1) {
            throw new BusinessException("businessRevision must be >= 1", HttpStatus.BAD_REQUEST, "INVALID_REVISION");
        }
        List<CommercialDecisionAuditRecord> revRecords = recordsForRevision(tenant, subjectId, businessRevision);
        List<MissingEvidenceLink> missing = revRecords.isEmpty()
                ? List.of(new MissingEvidenceLink(MissingLinkType.COMMERCIAL_DECISION,
                "no commercial decision recorded for subject " + subjectId + " revision " + businessRevision))
                : missingLinksFor(revRecords);
        String subjectType = revRecords.isEmpty() ? "QUOTE" : revRecords.get(0).subjectType();
        return new RevisionReplayView(
                tenant,
                subjectType,
                subjectId,
                businessRevision,
                false,
                false,
                false,
                List.copyOf(revRecords),
                List.copyOf(missing),
                missing.isEmpty());
    }

    /**
     * Replays stored capability &amp; media provenance digests without resending raw evidence.
     */
    public StoredEvidenceReplayView replayStoredEvidence(String tenantId, UUID auditRecordId) {
        String tenant = requireIdentity(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        CommercialDecisionAuditRecord record = findById(tenant, auditRecordId)
                .orElseThrow(() -> new ResourceNotFoundException("CommercialDecisionAudit", auditRecordId.toString()));
        requireVisibleQuoteSubject(record.subjectType(), record.subjectId());
        CapabilityEvidenceBinding cap = record.capabilityBinding();
        return new StoredEvidenceReplayView(
                record.id(),
                record.tenantId(),
                record.subjectId(),
                record.businessRevision(),
                cap.canonicalEvidenceDigest(),
                cap.capabilityProfileVersion(),
                cap.transport(),
                cap.accountTier(),
                cap.requestedModelId(),
                cap.returnedModelId(),
                cap.approvedReleaseId(),
                cap.observedReleaseId(),
                cap.releaseIdentityObserved(),
                cap.mediaEvidence(),
                false);
    }

    public List<CommercialDecisionAuditRecord> listBySubject(String tenantId, String subjectId) {
        CommercialDecisionAuditRepository repo = repo();
        if (repo != null) {
            return repo.findBySubject(tenantId, subjectId);
        }
        return List.copyOf(memBySubject.getOrDefault(tenantId + "|" + subjectId, List.of()));
    }

    private List<CommercialDecisionAuditRecord> recordsForRevision(
            String tenantId, String subjectId, int businessRevision) {
        CommercialDecisionAuditRepository repo = repo();
        if (repo != null) {
            return repo.findBySubjectAndRevision(tenantId, subjectId, businessRevision);
        }
        return listBySubject(tenantId, subjectId).stream()
                .filter(r -> r.businessRevision() == businessRevision)
                .toList();
    }

    private List<MissingEvidenceLink> missingLinksFor(List<CommercialDecisionAuditRecord> revRecords) {
        List<MissingEvidenceLink> missing = new ArrayList<>();
        for (CommercialDecisionAuditRecord record : revRecords) {
            PricingRuleOutcomeLineage p = record.pricingLineage();
            if (p == null || isBlank(p.pricingCalculationId())) {
                missing.add(new MissingEvidenceLink(MissingLinkType.PRICING_CALCULATION,
                        "pricingCalculationId is absent on audit record " + record.id()));
            }
            if (p == null || isBlank(p.waterfallTraceDigest())) {
                missing.add(new MissingEvidenceLink(MissingLinkType.WATERFALL_TRACE_DIGEST,
                        "waterfallTraceDigest is absent on audit record " + record.id()));
            }
            if (p == null || isBlank(p.inputsSnapshotDigest())) {
                missing.add(new MissingEvidenceLink(MissingLinkType.INPUTS_SNAPSHOT_DIGEST,
                        "inputsSnapshotDigest is absent on audit record " + record.id()));
            }
            if (isBlank(record.governanceVerdictId())) {
                missing.add(new MissingEvidenceLink(MissingLinkType.GOVERNANCE_VERDICT,
                        "governanceVerdictId is absent; no replacement verdict fabricated"));
            }
            if (isBlank(record.authorizationId())) {
                missing.add(new MissingEvidenceLink(MissingLinkType.AUTHORIZATION,
                        "authorizationId is absent on audit record " + record.id()));
            }
            if (isBlank(record.appliedLineId())) {
                missing.add(new MissingEvidenceLink(MissingLinkType.APPLIED_LINE,
                        "appliedLineId is absent on audit record " + record.id()));
            }
            if (isBlank(record.advisoryEvaluationId())) {
                missing.add(new MissingEvidenceLink(MissingLinkType.ADVISORY_EVALUATION,
                        "advisoryEvaluationId is absent (offline advisory model or no advisory run recorded); no replacement advice fabricated"));
            }
        }
        return missing;
    }

    private Optional<CommercialDecisionAuditRecord> findByDedupeKey(
            String tenantId, String subjectId, int businessRevision, String evaluationId) {
        CommercialDecisionAuditRepository repo = repo();
        if (repo != null) {
            return repo.findByDedupeKey(tenantId, subjectId, businessRevision, evaluationId);
        }
        return Optional.ofNullable(memByDedupeKey.get(dedupeKey(tenantId, subjectId, businessRevision, evaluationId)));
    }

    private Optional<CommercialDecisionAuditRecord> findById(String tenantId, UUID id) {
        CommercialDecisionAuditRepository repo = repo();
        if (repo != null) {
            return repo.findById(tenantId, id);
        }
        return Optional.ofNullable(memById.get(tenantId + "|" + id));
    }

    private CommercialDecisionAuditRecord persistAppendOnly(CommercialDecisionAuditRecord record) {
        CommercialDecisionAuditRepository repo = repo();
        if (repo != null) {
            repo.insertIfAbsent(record);
            return repo.findByDedupeKey(
                            record.tenantId(), record.subjectId(), record.businessRevision(), record.evaluationId())
                    .map(stored -> {
                        requireVisibleQuoteSubject(stored.subjectType(), stored.subjectId());
                        return stored.id().equals(record.id()) ? stored : asDuplicate(stored);
                    })
                    .orElseThrow(() -> new BusinessException(
                            "Commercial decision audit insert did not persist",
                            HttpStatus.CONFLICT, "AUDIT_INSERT_FAILED"));
        }
        String dKey = dedupeKey(record.tenantId(), record.subjectId(), record.businessRevision(), record.evaluationId());
        CommercialDecisionAuditRecord existing = memByDedupeKey.putIfAbsent(dKey, record);
        if (existing != null) {
            requireVisibleQuoteSubject(existing.subjectType(), existing.subjectId());
            return asDuplicate(existing);
        }
        memBySubject.computeIfAbsent(record.tenantId() + "|" + record.subjectId(), k -> new ArrayList<>())
                .add(record);
        memById.put(record.tenantId() + "|" + record.id(), record);
        return record;
    }

    private static void requireQuoteSubjectType(String subjectType) {
        if (subjectType == null || !"QUOTE".equalsIgnoreCase(subjectType.strip())) {
            throw new BusinessException("subjectType must be QUOTE",
                    HttpStatus.BAD_REQUEST, "UNSUPPORTED_SUBJECT_TYPE");
        }
    }

    private void requireVisibleQuoteSubject(String subjectType, String subjectId) {
        QuoteRepository quotes = quoteRepo();
        if (quotes == null || isBlank(subjectId)) {
            return;
        }
        requireQuoteSubjectType(subjectType);
        String id = subjectId.strip();
        try {
            QuoteVisibility.requireVisibleByUuid(quotes, UUID.fromString(id));
            return;
        } catch (IllegalArgumentException ignored) {
            // subjectId is not a UUID; try numeric id then quote number.
        }
        try {
            QuoteVisibility.requireVisible(quotes, Long.parseLong(id));
            return;
        } catch (NumberFormatException ignored) {
            // subjectId is a quote number or other commercial subject key.
        }
        QuoteVisibility.requireVisibleByNumber(quotes, id);
    }

    private CommercialDecisionAuditRepository repo() {
        return repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
    }

    private QuoteRepository quoteRepo() {
        return quoteRepositoryProvider == null ? null : quoteRepositoryProvider.getIfAvailable();
    }

    private static CommercialDecisionAuditRecord asDuplicate(CommercialDecisionAuditRecord r) {
        return new CommercialDecisionAuditRecord(
                r.id(), r.tenantId(), r.authorizedScope(), r.subjectType(), r.subjectId(),
                r.businessRevision(), r.intent(), r.effectiveTime(), r.correlationTraceId(),
                r.featureHash(), r.rubricVersion(), r.rubricDigest(), r.evaluatorId(),
                r.calibrationVersion(), r.evaluationId(), r.advisoryEvaluationId(),
                r.pricingLineage(), r.governanceVerdictId(), r.authorizationId(), r.appliedLineId(),
                r.capabilityBinding(), r.status(), r.requalificationRequired(), r.quarantineReason(),
                true, false, r.recordedBy(), r.recordedAt());
    }

    private static String dedupeKey(String tenant, String subject, int rev, String evalId) {
        return tenant + "|" + subject + "|" + rev + "|" + evalId;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s.strip();
    }

    private static String requireIdentity(String value, String code, String message) {
        if (isBlank(value)) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, code);
        }
        return value.strip();
    }

    private static String requireField(String value, String code, String message) {
        if (isBlank(value)) {
            throw new BusinessException(message, HttpStatus.BAD_REQUEST, code);
        }
        return value.strip();
    }
}
