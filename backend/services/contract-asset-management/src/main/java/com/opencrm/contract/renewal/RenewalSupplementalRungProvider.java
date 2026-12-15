package com.opencrm.contract.renewal;

import com.opencrm.contract.domain.documents.ContractHeader;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Supplemental evidence provider for {@code CLAUSE} and {@code RULES} renewal rungs plus
 * prior-uplift-applied markers that live outside {@code renewal_policy_record} (DRG-567 / L6-R03).
 */
public interface RenewalSupplementalRungProvider {

    RenewalSupplementalRungProvider EMPTY = new RenewalSupplementalRungProvider() {};

    default Optional<RenewalPolicyRung> findClauseRung(
            UUID tenantId, ContractHeader contract, UUID contractLineId, LocalDate effectiveOn) {
        return Optional.empty();
    }

    default Optional<RenewalPolicyRung> findRulesRung(
            UUID tenantId, ContractHeader contract, UUID contractLineId, LocalDate effectiveOn) {
        return Optional.empty();
    }

    default boolean isUpliftAlreadyApplied(
            UUID tenantId, ContractHeader contract, UUID contractLineId, LocalDate effectiveOn) {
        return false;
    }
}
