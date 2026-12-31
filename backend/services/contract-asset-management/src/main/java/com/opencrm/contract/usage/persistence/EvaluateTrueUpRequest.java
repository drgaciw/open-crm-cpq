package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.TrueUpPolicyRule;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Request DTO to evaluate and persist a capacity true-up assessment (DRG-569 / DRG-570).
 * Deliberately carries NO {@code tenantId}: derived strictly from verified JWT {@code tid}.
 * {@code snapshotId} is required: pricing reads only the attested frozen snapshot.
 * {@code snapshotFrozen} is ignored; freeze state is derived from the server snapshot record.
 * {@code excessOnly} is ignored; pricing mode comes from stored contract terms and defaults to excess-only.
 */
public record EvaluateTrueUpRequest(
        @NotBlank @Size(max = 128) String subscriptionId,
        @Size(max = 128) String contractId,
        @NotBlank @Size(max = 100) String metricCode,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be three upper-case letters")
        String currencyCode,
        @NotNull @DecimalMin("0") BigDecimal contractedEntitlement,
        @NotNull LocalDate assessmentDate,
        List<TrueUpPolicyRule> candidatePolicies,
        Boolean snapshotFrozen,
        UUID snapshotId,
        Boolean excessOnly) {

    public EvaluateTrueUpRequest(
            String subscriptionId,
            String contractId,
            String metricCode,
            String currencyCode,
            BigDecimal contractedEntitlement,
            LocalDate assessmentDate,
            List<TrueUpPolicyRule> candidatePolicies,
            Boolean snapshotFrozen) {
        this(subscriptionId, contractId, metricCode, currencyCode, contractedEntitlement,
                assessmentDate, candidatePolicies, snapshotFrozen, null, null);
    }

    public EvaluateTrueUpRequest(
            String subscriptionId,
            String contractId,
            String metricCode,
            String currencyCode,
            BigDecimal contractedEntitlement,
            LocalDate assessmentDate,
            List<TrueUpPolicyRule> candidatePolicies,
            Boolean snapshotFrozen,
            UUID snapshotId) {
        this(subscriptionId, contractId, metricCode, currencyCode, contractedEntitlement,
                assessmentDate, candidatePolicies, snapshotFrozen, snapshotId, null);
    }
}
