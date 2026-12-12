package com.opencrm.pricing.rebate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Request and response DTO records for DRG-499 partner rebate programs, accruals, and balances.
 */
public final class RebateDtos {

    private RebateDtos() {
    }

    public record RebateTier(
            BigDecimal minAmount,
            BigDecimal maxAmount,
            BigDecimal ratePct) {
    }

    public record DefineRebateProgramRequest(
            String partnerId,
            String programCode,
            String name,
            String currency,
            RebateType rebateType,
            BigDecimal ratePct,
            List<RebateTier> tiers,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            RebateProgramStatus status) {
    }

    public record RebateProgramDto(
            UUID id,
            String tenantId,
            String partnerId,
            String programCode,
            String name,
            String currency,
            RebateType rebateType,
            BigDecimal ratePct,
            List<RebateTier> tiers,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            RebateProgramStatus status,
            String createdBy,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record AccrueRebateRequest(
            UUID programId,
            String partnerId,
            String contractId,
            String idempotencyKey,
            BigDecimal eligibleAmount,
            String currency,
            LocalDate activationDate) {
    }

    public record RebateAccrualDto(
            UUID id,
            String tenantId,
            UUID programId,
            String partnerId,
            String contractId,
            String idempotencyKey,
            BigDecimal eligibleAmount,
            BigDecimal accruedAmount,
            String currency,
            BigDecimal appliedRatePct,
            Instant accruedAt,
            String recordedBy,
            boolean idempotentReplay) {
    }

    public record ProgramBalanceSummary(
            UUID programId,
            String programCode,
            String programName,
            String currency,
            BigDecimal accruedTotal,
            long accrualCount) {
    }

    public record CurrencyRebateBalance(
            String currency,
            BigDecimal totalAccrued,
            long accrualCount,
            List<ProgramBalanceSummary> byProgram) {
    }

    public record PartnerRebateBalanceDto(
            String tenantId,
            String partnerId,
            List<CurrencyRebateBalance> balancesByCurrency) {
    }
}
