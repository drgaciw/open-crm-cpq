package com.opencrm.pricing.rebate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain event published via Spring {@link org.springframework.context.ApplicationEventPublisher}
 * when a new {@link RebateAccrual} is appended to the ledger (DRG-499 / BC-16-04).
 * Never emitted on idempotent replay.
 */
public record RebateAccruedEvent(
        UUID accrualId,
        String tenantId,
        UUID programId,
        String partnerId,
        String contractId,
        String idempotencyKey,
        BigDecimal eligibleAmount,
        BigDecimal accruedAmount,
        String currency,
        BigDecimal appliedRatePct,
        Instant accruedAt) {
}
