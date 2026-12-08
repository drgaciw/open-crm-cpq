package com.opencrm.pricing.maintenance;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.util.List;

/**
 * DRG-571 deterministic maintenance pricing request and response DTOs.
 */
public final class MaintenancePricingDtos {

    private MaintenancePricingDtos() {
    }

    /** Five-rung precedence order: CLAUSE -> LINE -> AGREEMENT -> ACCOUNT -> DEFAULT. */
    public enum PrecedenceRung {
        CLAUSE,
        LINE,
        AGREEMENT,
        ACCOUNT,
        DEFAULT
    }

    /** Supported maintenance calculation basis in this slice. */
    public enum MaintenanceBasis {
        LICENCE_NET
    }

    /** Explicit reinstatement policy inputs; reinstatement defaults OFF when omitted. */
    public record ReinstatementPolicyInput(
            Boolean enabled,
            BigDecimal feePct,
            Integer maxLapseDays,
            Integer daysInYear
    ) {
    }

    /** Single precedence rung supplying any subset of maintenance policy fields. */
    public record PolicyRungInput(
            @NotNull PrecedenceRung rung,
            String sourceId,
            BigDecimal maintenancePercent,
            BigDecimal maintenanceUpliftPct,
            Boolean recalcOnLicenceChange,
            @Valid ReinstatementPolicyInput reinstatementPolicy
    ) {
    }

    /**
     * Stateless maintenance pricing evaluation request.
     *
     * <p>No default 20% maintenance percentage is ever invented: at least one precedence rung must
     * supply a positive {@code maintenancePercent} (0 &lt; pct &lt;= 100) or evaluation fails closed
     * with HTTP 422 {@code MAINTENANCE_PERCENT_REQUIRED}.</p>
     */
    public record MaintenancePricingRequest(
            @NotBlank
            @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be three upper-case letters")
            String currencyCode,
            MaintenanceBasis basis,
            @NotNull BigDecimal licenceNetUnitPrice,
            @NotNull BigDecimal linkedPerpetualQuantity,
            BigDecimal newPerpetualQuantity,
            BigDecimal maintenanceQuantity,
            BigDecimal priorMaintenanceAnnual,
            Integer lapsedDays,
            @Valid List<PolicyRungInput> rungs
    ) {
    }

    /** Winning precedence rung trace entry for one resolved maintenance parameter. */
    public record FieldSource(
            String field,
            PrecedenceRung winningRung,
            String sourceId,
            String resolvedValue
    ) {
    }

    /** Resolved reinstatement summary. */
    public record ReinstatementBreakdown(
            boolean enabled,
            int lapsedDays,
            BigDecimal feePct,
            Integer maxLapseDays,
            int daysInYear,
            BigDecimal backMaintenanceAmount,
            BigDecimal reinstatementFeeAmount,
            BigDecimal totalReinstatementAmount
    ) {
    }

    /** Deterministic maintenance pricing response with winning-rung trace and SHA-256 digest. */
    public record MaintenancePricingResponse(
            String currencyCode,
            MaintenanceBasis basis,
            BigDecimal maintenancePercent,
            BigDecimal maintenanceUpliftPct,
            boolean recalcOnLicenceChange,
            BigDecimal linkedQuantity,
            BigDecimal licenceNetUnitPrice,
            BigDecimal unitMaintenanceAnnual,
            BigDecimal baseMaintenanceAnnual,
            BigDecimal priorMaintenanceAnnual,
            BigDecimal upliftAmount,
            BigDecimal renewedAnnual,
            ReinstatementBreakdown reinstatement,
            BigDecimal totalDue,
            List<FieldSource> fieldSources,
            String traceDigest
    ) {
    }
}
