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

/**
 * Request DTO to evaluate and persist a capacity true-up assessment (DRG-569).
 * Deliberately carries NO {@code tenantId}: derived strictly from verified JWT {@code tid}.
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
        Boolean snapshotFrozen) {
}
