package com.opencrm.contract.maintenance;

import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.domain.documents.ContractLineStatus;
import com.opencrm.contract.domain.documents.LicenseModel;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Fail-closed DTOs for DRG-556 perpetual licence + maintenance linkage and RN5 renewal eligibility.
 * Tenant is NEVER accepted from a request body — derived strictly from verified JWT {@code tid}.
 */
public final class PerpetualMaintenanceDtos {

    private PerpetualMaintenanceDtos() {
    }

    public enum RenewalLineAction {
        RENEW,
        REMOVE,
        NO_CHANGE,
        VERSION_DATE_REFRESH
    }

    public record RegisterLicensedLineRequest(
            @NotNull @Min(1) Integer lineNo,
            @NotBlank @Size(max = 64) String acceptedLineUuid,
            @Size(max = 255) String quoteId,
            @NotBlank @Size(max = 255) String productExternalId,
            @Size(max = 255) String productName,
            @NotNull @DecimalMin("0") BigDecimal quantity,
            ContractLineStatus status,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            @NotNull ChargeType chargeType,
            @NotNull LicenseModel licenseModel,
            Boolean isPermanent,
            UUID relatedPerpetualLineId) {
    }

    public record ContractLineDto(
            UUID id,
            UUID tenantId,
            UUID contractId,
            Integer lineNo,
            String acceptedLineUuid,
            String quoteId,
            String productExternalId,
            String productName,
            BigDecimal quantity,
            ContractLineStatus status,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            ChargeType chargeType,
            LicenseModel licenseModel,
            boolean isPermanent,
            UUID relatedPerpetualLineId,
            Instant createdAt,
            String createdBy) {
    }

    public record RenewalEligibilityRequest(
            @NotNull UUID contractLineId,
            @NotNull RenewalLineAction action) {
    }

    public record RenewalEligibilityResponse(
            UUID contractId,
            UUID contractLineId,
            LicenseModel licenseModel,
            boolean isPermanent,
            RenewalLineAction requestedAction,
            RenewalLineAction resultingAction,
            boolean eligible,
            String refusalCode,
            String reason,
            UUID relatedPerpetualLineId,
            Boolean licenceRenewed,
            List<UUID> linkedActiveMaintenanceLineIds) {
    }
}
