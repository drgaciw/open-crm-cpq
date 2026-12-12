package com.opencrm.product.sellpermission;

import com.opencrm.product.catalog.ProductStatus;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Request and response DTOs for DRG-418 (A1.1..A1.3) dated commercial sell permissions and retirement records.
 */
public final class SellPermissionDtos {

    private SellPermissionDtos() {
    }

    public record UpsertSellPermissionRequest(
            Long successorProductId,
            boolean newSalesAllowed,
            LocalDate newSalesEffectiveFrom,
            LocalDate newSalesCutoffDate,
            String newSalesExceptionIntent,
            boolean renewalsAllowed,
            LocalDate renewalsCutoffDate,
            boolean coTermsAllowed,
            LocalDate coTermsCutoffDate,
            boolean expansionAllowed,
            LocalDate expansionCutoffDate,
            boolean supportAllowed,
            LocalDate supportCutoffDate,
            boolean requireIncumbentEntitlement) {
    }

    public record AdminSellPermissionPreviewDto(
            Long productId,
            String sku,
            ProductStatus lifecycleStatus,
            Long successorProductId,
            String successorSku,
            boolean newSalesAllowed,
            LocalDate newSalesEffectiveFrom,
            LocalDate newSalesCutoffDate,
            String newSalesExceptionIntent,
            boolean renewalsAllowed,
            LocalDate renewalsCutoffDate,
            boolean coTermsAllowed,
            LocalDate coTermsCutoffDate,
            boolean expansionAllowed,
            LocalDate expansionCutoffDate,
            boolean supportAllowed,
            LocalDate supportCutoffDate,
            boolean requireIncumbentEntitlement,
            RetirementRecordDto retirementRecord) {
    }

    public record SellPermissionCheckRequest(
            Long productId,
            CommercialAction action,
            String accountId,
            boolean incumbentEntitled,
            LocalDate incumbentEntitlementEndDate,
            String segment,
            String region,
            String sellingChannel,
            String releaseVersion,
            LocalDate asOf,
            String exceptionIntent) {
    }

    public record SellPermissionDecisionDto(
            Long productId,
            String sku,
            ProductStatus lifecycleStatus,
            CommercialAction action,
            boolean permitted,
            String errorCode,
            String message,
            Long suggestedSuccessorProductId,
            String suggestedSuccessorSku,
            LocalDate supportPermittedThrough) {
    }

    public record RetireProductCommand(
            String actorId,
            LocalDate effectiveDate,
            String reason) {
    }

    public record RetirementRecordDto(
            Long productId,
            String sku,
            String actorId,
            LocalDate effectiveDate,
            String reason,
            Instant recordedAt) {
        public static RetirementRecordDto from(ProductRetirementRecord record) {
            return new RetirementRecordDto(
                    record.getProductId(),
                    record.getSku(),
                    record.getActorId(),
                    record.getEffectiveDate(),
                    record.getReason(),
                    record.getRecordedAt());
        }
    }
}
