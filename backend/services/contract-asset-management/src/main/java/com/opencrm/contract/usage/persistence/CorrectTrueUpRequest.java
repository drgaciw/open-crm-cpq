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
 * Authorized correction of a finalized true-up. Creates a linked revision; the original
 * assessment and original snapshot evidence stay immutable.
 */
public record CorrectTrueUpRequest(
        @NotNull UUID parentAssessmentId,
        @NotNull UUID correctedSnapshotId,
        @NotBlank @Size(max = 255) String correctionApprovalRef,
        @NotBlank @Size(max = 255) String approverActor,
        @NotBlank @Size(max = 128) String subscriptionId,
        @Size(max = 128) String contractId,
        @NotBlank @Size(max = 100) String metricCode,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be three upper-case letters")
        String currencyCode,
        @NotNull @DecimalMin("0") BigDecimal contractedEntitlement,
        @NotNull LocalDate assessmentDate,
        List<TrueUpPolicyRule> candidatePolicies,
        Boolean excessOnly) {
}
