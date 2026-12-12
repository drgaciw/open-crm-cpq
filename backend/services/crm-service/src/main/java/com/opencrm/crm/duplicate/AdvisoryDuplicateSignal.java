package com.opencrm.crm.duplicate;

import java.math.BigDecimal;

/**
 * DRG-517 (A4.2) advisory same-entity signal submitted for steward-hold evaluation.
 * Model confidence is strictly advisory and NEVER authorizes auto-merge or raises a verification band.
 */
public record AdvisoryDuplicateSignal(
        String sourceEntityRef,
        String candidateEntityRef,
        DuplicateCandidateType pairType,
        BigDecimal modelSameEntityConfidence,
        String baselineVerificationBand,
        boolean conflictsWithVerifiedOwnership,
        boolean conflictsWithHumanEnteredData,
        String modelId,
        String correlationId) {
}
