package com.opencrm.approval.decision;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * DRG-310 (A3.1..A3.4) / DRG-442..445 (A2.1..A2.3): read projection of an append-only {@link DecisionRecord},
 * keeping evaluator/advisory IDs and tiers strictly separate from commercial policy verdicts, approval routes,
 * human dispositions, and release-identity quarantine metadata.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DecisionRecordDto {

    private String decisionId;
    private DecisionType decisionType;
    private DecisionVerdict verdict;
    private String quoteId;
    private String quoteVersion;
    private String tenantId;
    private Long approvalRequestId;
    private String approverId;
    private String rationale;
    private String thresholds;
    private String correlationId;
    private String sourceEventType;
    private String sourceEventId;
    private Instant decidedAt;
    private Instant recordedAt;

    private String advisoryEvaluationId;
    private String pricingCalculationId;
    private String policyVerdictId;
    private String authorizedActionId;

    private String advisoryTier;
    private String advisoryVocabulary;
    private String minimumPolicyTier;
    private String actualRouteTiers;
    private String humanDisposition;

    private String capabilityProfileVersion;
    private String requestedModelId;
    private String returnedModelId;
    private String approvedReleaseId;
    private String observedReleaseId;
    private boolean releaseQuarantined;
    private String canonicalEvidenceDigest;
}
