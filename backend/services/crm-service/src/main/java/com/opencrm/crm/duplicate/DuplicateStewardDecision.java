package com.opencrm.crm.duplicate;

import java.math.BigDecimal;

/**
 * DRG-517 (A4.2) steward-review decision for an advisory duplicate signal.
 *
 * <p>{@code autoMergeAuthorized} and {@code accountMutated} are ALWAYS {@code false}; only an explicit
 * user-driven BC-12-04 merge workflow may alter or merge accounts.</p>
 */
public record DuplicateStewardDecision(
        String sourceEntityRef,
        String candidateEntityRef,
        DuplicateStewardStatus status,
        String holdReason,
        String effectiveVerificationBand,
        BigDecimal auditOnlyModelConfidence,
        boolean autoMergeAuthorized,
        boolean accountMutated,
        String requiredWorkflow) {

    public static final String REASON_CONFLICTS_WITH_VERIFIED_OWNERSHIP = "CONFLICTS_WITH_VERIFIED_OWNERSHIP";
    public static final String REASON_CONFLICTS_WITH_HUMAN_DATA = "CONFLICTS_WITH_HUMAN_DATA";
    public static final String REQUIRED_MERGE_WORKFLOW = "POST /api/v1/organizations/merge (BC-12-04)";

    public enum DuplicateStewardStatus {
        STEWARD_CONFLICT_HOLD,
        STEWARD_REVIEW_SUGGESTED
    }
}
