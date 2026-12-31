package com.opencrm.quote.evidence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Domain models for DRG-612 (Decision A3.1..A3.4) append-only commercial-decision audit mechanism
 * joining pricing-rule outcomes &amp; applied lines to calculation, governance verdict, authorization,
 * and capability release identity by immutable IDs.
 */
public final class CommercialDecisionAuditModels {

    private CommercialDecisionAuditModels() {
    }

    public enum CommercialAuditStatus {
        ACTIVE,
        SUPERSEDED,
        QUARANTINED_RELEASE_DRIFT
    }

    public enum MissingLinkType {
        ADVISORY_EVALUATION,
        PRICING_CALCULATION,
        WATERFALL_TRACE_DIGEST,
        INPUTS_SNAPSHOT_DIGEST,
        GOVERNANCE_VERDICT,
        AUTHORIZATION,
        APPLIED_LINE,
        COMMERCIAL_DECISION
    }

    public record MissingEvidenceLink(MissingLinkType linkType, String reason) {
    }

    /** Optional media evidence descriptor enabling stored replay without resending raw evidence. */
    public record MediaEvidenceRef(
            String assetDigest,
            String transformationVersion,
            String authorizedRange) {
    }

    /** Pricing-rule outcome &amp; PolicyDecision lineage joined by immutable IDs (zero edits to PricingAuditLog). */
    public record PricingRuleOutcomeLineage(
            String pricingCalculationId,
            String policyId,
            String policyVersion,
            String mode,
            List<String> rulesFired,
            String waterfallTraceDigest,
            String inputsSnapshotDigest) {

        public PricingRuleOutcomeLineage {
            rulesFired = rulesFired == null ? List.of() : List.copyOf(rulesFired);
        }
    }

    /** Advisory/model capability &amp; release-identity binding (A3.4). */
    public record CapabilityEvidenceBinding(
            String capabilityProfileVersion,
            String transport,
            String accountTier,
            String requestedModelId,
            String returnedModelId,
            String approvedReleaseId,
            String observedReleaseId,
            boolean releaseIdentityObserved,
            String canonicalEvidenceDigest,
            List<MediaEvidenceRef> mediaEvidence) {

        public CapabilityEvidenceBinding {
            mediaEvidence = mediaEvidence == null ? List.of() : List.copyOf(mediaEvidence);
        }
    }

    /**
     * A3.1 10-field strict reuse key preventing any cross-subject, cross-version, or cross-tenant reuse.
     */
    public record ExactReuseKey(
            String tenantId,
            String authorizedScope,
            String subjectId,
            int businessRevision,
            String intent,
            Instant effectiveTime,
            String featureHash,
            String rubricDigest,
            String evaluatorId,
            String calibrationVersion) {
    }

    public record RecordCommercialDecisionCommand(
            String authorizedScope,
            String subjectType,
            String subjectId,
            int businessRevision,
            String intent,
            Instant effectiveTime,
            String correlationTraceId,
            String featureHash,
            String rubricVersion,
            String rubricDigest,
            String evaluatorId,
            String calibrationVersion,
            String evaluationId,
            String advisoryEvaluationId,
            PricingRuleOutcomeLineage pricingLineage,
            String governanceVerdictId,
            String authorizationId,
            String appliedLineId,
            CapabilityEvidenceBinding capabilityBinding) {
    }

    /** Append-only commercial-decision audit record. */
    public record CommercialDecisionAuditRecord(
            UUID id,
            String tenantId,
            String authorizedScope,
            String subjectType,
            String subjectId,
            int businessRevision,
            String intent,
            Instant effectiveTime,
            String correlationTraceId,
            String featureHash,
            String rubricVersion,
            String rubricDigest,
            String evaluatorId,
            String calibrationVersion,
            String evaluationId,
            String advisoryEvaluationId,
            PricingRuleOutcomeLineage pricingLineage,
            String governanceVerdictId,
            String authorizationId,
            String appliedLineId,
            CapabilityEvidenceBinding capabilityBinding,
            CommercialAuditStatus status,
            boolean requalificationRequired,
            String quarantineReason,
            boolean idempotentDuplicate,
            boolean businessSubjectMutated,
            String recordedBy,
            Instant recordedAt) {

        public boolean cacheReusable() {
            return status == CommercialAuditStatus.ACTIVE && !requalificationRequired;
        }
    }

    /**
     * A3.3 read-only offline immutable-ID audit trace surfacing missing links explicitly without
     * invoking live models or fabricating replacement verdicts.
     */
    public record ImmutableAuditTraceView(
            String tenantId,
            String subjectType,
            String subjectId,
            int businessRevision,
            String correlationTraceId,
            boolean offlineModelCallsMade,
            boolean verdictFabricated,
            List<CommercialDecisionAuditRecord> records,
            CommercialDecisionAuditRecord activeRecord,
            List<MissingEvidenceLink> missingLinks,
            boolean complete) {
    }

    /**
     * Historical replay of every stored commercial decision for one quote revision.
     * Later revisions never rewrite this view; missing evidence is listed explicitly.
     */
    public record RevisionReplayView(
            String tenantId,
            String subjectType,
            String subjectId,
            int businessRevision,
            boolean evaluatorInvoked,
            boolean verdictFabricated,
            boolean resentRawEvidence,
            List<CommercialDecisionAuditRecord> records,
            List<MissingEvidenceLink> missingLinks,
            boolean complete) {
    }

    /** Stored capability &amp; media evidence replay view without resending raw evidence. */
    public record StoredEvidenceReplayView(
            UUID auditRecordId,
            String tenantId,
            String subjectId,
            int businessRevision,
            String canonicalEvidenceDigest,
            String capabilityProfileVersion,
            String transport,
            String accountTier,
            String requestedModelId,
            String returnedModelId,
            String approvedReleaseId,
            String observedReleaseId,
            boolean releaseIdentityObserved,
            List<MediaEvidenceRef> mediaEvidence,
            boolean resentRawEvidence) {
    }
}
