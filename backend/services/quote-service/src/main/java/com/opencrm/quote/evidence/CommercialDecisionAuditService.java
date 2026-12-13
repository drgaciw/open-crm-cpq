package com.opencrm.quote.evidence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CapabilityEvidenceBinding;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialAuditStatus;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialDecisionAuditRecord;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ExactReuseKey;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ImmutableAuditTraceView;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MissingEvidenceLink;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MissingLinkType;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.PricingRuleOutcomeLineage;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RecordCommercialDecisionCommand;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.StoredEvidenceReplayView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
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
    private final Clock clock;

    // Fallback in-memory append-only stores for Docker-less unit tests
    private final Map<String, CommercialDecisionAuditRecord> memByDedupeKey = new ConcurrentHashMap<>();
    private final Map<String, List<CommercialDecisionAuditRecord>> memBySubject = new ConcurrentHashMap<>();
    private final Map<String, CommercialDecisionAuditRecord> memById = new ConcurrentHashMap<>();

    @Autowired
    public CommercialDecisionAuditService(ObjectProvider<CommercialDecisionAuditRepository> repositoryProvider) {
        this(repositoryProvider, Clock.systemUTC());
    }

    CommercialDecisionAuditService(ObjectProvider<CommercialDecisionAuditRepository> repositoryProvider, Clock clock) {
        this.repositoryProvider = repositoryProvider;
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
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String actor = requireNonBlank(actorId, ACTOR_REQUIRED, "Verified principal actor is required");
        if (cmd == null) {
            throw new BusinessException("Commercial decision audit command is required",
                    HttpStatus.BAD_REQUEST, "AUDIT_COMMAND_REQUIRED");
        }
        String subjectId = requireNonBlank(cmd.subjectId(), "SUBJECT_ID_REQUIRED", "subjectId is required");
        String evalId = requireNonBlank(cmd.evaluationId(), "EVALUATION_ID_REQUIRED", "evaluationId is required");
        if (cmd.businessRevision() < 1) {
            throw new BusinessException("businessRevision must be >= 1", HttpStatus.BAD_REQUEST, "INVALID_REVISION");
        }
        if (cmd.capabilityBinding() == null) {
            throw new BusinessException("capabilityBinding is required", HttpStatus.BAD_REQUEST, "CAPABILITY_BINDING_REQUIRED");
        }

        // A3.2: Idempotent deduplication on (tenantId, subjectId, businessRevision, evaluationId)
        Optional<CommercialDecisionAuditRecord> duplicate = findByDedupeKey(tenant, subjectId, cmd.businessRevision(), evalId);
        if (duplicate.isPresent()) {
            return asDuplicate(duplicate.get());
        }

        // A3.4: Normalize release-identity observation truth (never label an absent/inferred release as observed!)
        CapabilityEvidenceBinding rawCap = cmd.capabilityBinding();
        String observedRelease = isBlank(rawCap.observedReleaseId()) ? null : rawCap.observedReleaseId().strip();
        boolean trulyObserved = observedRelease != null && rawCap.releaseIdentityObserved();
        String approvedRelease = isBlank(rawCap.approvedReleaseId()) ? null : rawCap.approvedReleaseId().strip();

        CapabilityEvidenceBinding normalizedCap = new CapabilityEvidenceBinding(
                requireNonBlank(rawCap.capabilityProfileVersion(), "CAPABILITY_PROFILE_REQUIRED", "capabilityProfileVersion is required"),
                requireNonBlank(rawCap.transport(), "TRANSPORT_REQUIRED", "transport is required"),
                requireNonBlank(rawCap.accountTier(), "ACCOUNT_TIER_REQUIRED", "accountTier is required"),
                requireNonBlank(rawCap.requestedModelId(), "REQUESTED_MODEL_REQUIRED", "requestedModelId is required"),
                isBlank(rawCap.returnedModelId()) ? null : rawCap.returnedModelId().strip(),
                approvedRelease,
                observedRelease,
                trulyObserved,
                requireNonBlank(rawCap.canonicalEvidenceDigest(), "EVIDENCE_DIGEST_REQUIRED", "canonicalEvidenceDigest is required"),
                rawCap.mediaEvidence());

        boolean releaseDrift = false;
        String quarantineReason = null;
        if (approvedRelease != null) {
            if (!trulyObserved) {
                releaseDrift = true;
                quarantineReason = RELEASE_IDENTITY_NOT_OBSERVED
                        + ": approved=" + approvedRelease + ", observed=<unobserved>";
            } else if (!approvedRelease.equals(observedRelease)) {
                releaseDrift = true;
                quarantineReason = RELEASE_DRIFT_DETECTED
                        + ": requested=" + normalizedCap.requestedModelId()
                        + ", approved=" + approvedRelease
                        + ", observed=" + observedRelease;
            }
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
                requireNonBlank(cmd.authorizedScope(), "SCOPE_REQUIRED", "authorizedScope is required"),
                requireNonBlank(cmd.subjectType(), "SUBJECT_TYPE_REQUIRED", "subjectType is required"),
                subjectId,
                cmd.businessRevision(),
                requireNonBlank(cmd.intent(), "INTENT_REQUIRED", "intent is required"),
                Objects.requireNonNull(cmd.effectiveTime(), "effectiveTime is required"),
                requireNonBlank(cmd.correlationTraceId(), "CORRELATION_TRACE_REQUIRED", "correlationTraceId is required"),
                requireNonBlank(cmd.featureHash(), "FEATURE_HASH_REQUIRED", "featureHash is required"),
                requireNonBlank(cmd.rubricVersion(), "RUBRIC_VERSION_REQUIRED", "rubricVersion is required"),
                requireNonBlank(cmd.rubricDigest(), "RUBRIC_DIGEST_REQUIRED", "rubricDigest is required"),
                requireNonBlank(cmd.evaluatorId(), "EVALUATOR_ID_REQUIRED", "evaluatorId is required"),
                requireNonBlank(cmd.calibrationVersion(), "CALIBRATION_VERSION_REQUIRED", "calibrationVersion is required"),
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

        persistAppendOnly(record);
        return record;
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
        // Ensure candidate is not superseded by a newer revision on the same subject
        Optional<CommercialDecisionAuditRecord> activeForSubject = resolveActiveRecord(key.tenantId(), key.subjectId());
        if (activeForSubject.isEmpty() || activeForSubject.get().businessRevision() > candidate.get().businessRevision()) {
            return Optional.empty();
        }
        return candidate;
    }

    /**
     * A3.2: Returns the single active visible record for a subject (highest non-quarantined business revision).
     */
    public Optional<CommercialDecisionAuditRecord> resolveActiveRecord(String tenantId, String subjectId) {
        requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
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
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        List<CommercialDecisionAuditRecord> allForSubject = listBySubject(tenant, subjectId);
        List<CommercialDecisionAuditRecord> revRecords = allForSubject.stream()
                .filter(r -> r.businessRevision() == businessRevision)
                .toList();

        if (revRecords.isEmpty()) {
            throw new ResourceNotFoundException("CommercialDecisionAudit", subjectId + "@v" + businessRevision);
        }

        CommercialDecisionAuditRecord primary = revRecords.stream()
                .filter(r -> r.status() == CommercialAuditStatus.ACTIVE)
                .findFirst()
                .orElse(revRecords.get(0));

        List<MissingEvidenceLink> missing = new ArrayList<>();
        PricingRuleOutcomeLineage p = primary.pricingLineage();
        if (p == null || isBlank(p.pricingCalculationId())) {
            missing.add(new MissingEvidenceLink(MissingLinkType.PRICING_CALCULATION,
                    "pricingCalculationId is absent on audit record " + primary.id()));
        }
        if (p == null || isBlank(p.waterfallTraceDigest())) {
            missing.add(new MissingEvidenceLink(MissingLinkType.WATERFALL_TRACE_DIGEST,
                    "waterfallTraceDigest is absent on audit record " + primary.id()));
        }
        if (p == null || isBlank(p.inputsSnapshotDigest())) {
            missing.add(new MissingEvidenceLink(MissingLinkType.INPUTS_SNAPSHOT_DIGEST,
                    "inputsSnapshotDigest is absent on audit record " + primary.id()));
        }
        if (isBlank(primary.governanceVerdictId())) {
            missing.add(new MissingEvidenceLink(MissingLinkType.GOVERNANCE_VERDICT,
                    "governanceVerdictId is absent; no replacement verdict fabricated"));
        }
        if (isBlank(primary.authorizationId())) {
            missing.add(new MissingEvidenceLink(MissingLinkType.AUTHORIZATION,
                    "authorizationId is absent on audit record " + primary.id()));
        }
        if (isBlank(primary.appliedLineId())) {
            missing.add(new MissingEvidenceLink(MissingLinkType.APPLIED_LINE,
                    "appliedLineId is absent on audit record " + primary.id()));
        }
        if (isBlank(primary.advisoryEvaluationId())) {
            missing.add(new MissingEvidenceLink(MissingLinkType.ADVISORY_EVALUATION,
                    "advisoryEvaluationId is absent (offline advisory model or no advisory run recorded); no replacement advice fabricated"));
        }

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
     * Replays stored capability &amp; media provenance digests without resending raw evidence.
     */
    public StoredEvidenceReplayView replayStoredEvidence(String tenantId, UUID auditRecordId) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        CommercialDecisionAuditRecord record = findById(tenant, auditRecordId)
                .orElseThrow(() -> new ResourceNotFoundException("CommercialDecisionAudit", auditRecordId.toString()));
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

    private void persistAppendOnly(CommercialDecisionAuditRecord record) {
        CommercialDecisionAuditRepository repo = repo();
        if (repo != null) {
            repo.insertIfAbsent(record);
        }
        String dKey = dedupeKey(record.tenantId(), record.subjectId(), record.businessRevision(), record.evaluationId());
        if (memByDedupeKey.putIfAbsent(dKey, record) == null) {
            memBySubject.computeIfAbsent(record.tenantId() + "|" + record.subjectId(), k -> new ArrayList<>())
                    .add(record);
            memById.put(record.tenantId() + "|" + record.id(), record);
        }
    }

    private CommercialDecisionAuditRepository repo() {
        return repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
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

    private static String requireNonBlank(String value, String code, String message) {
        if (isBlank(value)) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, code);
        }
        return value.strip();
    }
}
