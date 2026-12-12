package com.opencrm.quote.evidence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * DRG-312 (BC-20-04, A3.1..A3.3): Persisted revision-bound advisory evidence record stored in
 * {@code quote.quote_advisory_evidence}. Strictly bound to {@code (tenantId, quoteId, quoteVersion,
 * rubricVersion, rubricDigest, featureHash, evaluatorVersion, calibrationVersion)} so two quotes with
 * identical feature bands, different revisions, different rubrics, or different tenants NEVER share
 * or reuse an advisory record.
 */
public record QuoteAdvisoryEvidenceRecord(
        UUID id,
        String tenantId,
        UUID quoteId,
        int quoteVersion,
        String traceId,
        String advisoryEvaluationId,
        String pricingCalculationId,
        String policyVerdictId,
        String authorizedActionId,
        String rubricVersion,
        String rubricDigest,
        String featureHash,
        String evaluatorVersion,
        String calibrationVersion,
        String capabilityProfileVersion,
        String requestedModelId,
        String returnedModelId,
        String approvedReleaseId,
        String observedReleaseId,
        String canonicalEvidenceDigest,
        AdvisoryEvidenceStatus status,
        String payloadJson,
        Instant recordedAt) {

    /**
     * A3.1: True ONLY when this record is {@link AdvisoryEvidenceStatus#CURRENT} and matches ALL 8
     * binding coordinates (tenant, quote UUID, revision, rubric version, rubric digest, feature hash,
     * evaluator version, and calibration version).
     */
    public boolean isReusableFor(
            String tenantId,
            UUID quoteId,
            int quoteVersion,
            String rubricVersion,
            String rubricDigest,
            String featureHash,
            String evaluatorVersion,
            String calibrationVersion) {
        if (this.status != AdvisoryEvidenceStatus.CURRENT) {
            return false;
        }
        return Objects.equals(this.tenantId, tenantId)
                && Objects.equals(this.quoteId, quoteId)
                && this.quoteVersion == quoteVersion
                && Objects.equals(this.rubricVersion, rubricVersion)
                && Objects.equals(this.rubricDigest, rubricDigest)
                && Objects.equals(this.featureHash, featureHash)
                && Objects.equals(this.evaluatorVersion, evaluatorVersion)
                && Objects.equals(this.calibrationVersion, calibrationVersion);
    }
}
