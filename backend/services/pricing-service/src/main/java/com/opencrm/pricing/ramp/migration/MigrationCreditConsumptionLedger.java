package com.opencrm.pricing.ramp.migration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared persistent credit-consumption ledger backed by Flyway V23
 * {@code pricing.migration_credit_consumptions} ({@code UNIQUE (tenant_id, credit_ref)}).
 *
 * <p>Enforces single consumption of any migration/conversion credit across both immediate conversion
 * ({@link #CHANNEL_IMMEDIATE_CONVERSION}) and phased hybrid migration ({@link #CHANNEL_PHASED_MIGRATION})
 * so hybrid retries cannot double-consume credits.</p>
 */
public interface MigrationCreditConsumptionLedger {

    String ERR_CREDIT_ALREADY_CONSUMED = "MIGRATION_CREDIT_ALREADY_CONSUMED";
    String ERR_INVALID_CREDIT_CLAIM = "INVALID_MIGRATION_CREDIT_CLAIM";

    String CHANNEL_IMMEDIATE_CONVERSION = "IMMEDIATE_CONVERSION";
    String CHANNEL_PHASED_MIGRATION = "PHASED_MIGRATION";

    record CreditConsumptionClaim(
            String tenantId,
            String creditRef,
            String sourceContractId,
            String targetContractId,
            BigDecimal consumedAmount,
            String currency,
            String consumptionChannel,
            String consumedBy
    ) {
    }

    record CreditConsumptionRecord(
            UUID id,
            String tenantId,
            String creditRef,
            String sourceContractId,
            String targetContractId,
            BigDecimal consumedAmount,
            String currency,
            String consumptionChannel,
            String consumedBy,
            Instant consumedAt
    ) {
    }

    /**
     * Atomically claims {@code (tenantId, creditRef)} in {@code pricing.migration_credit_consumptions}.
     * Throws HTTP 409 {@link #ERR_CREDIT_ALREADY_CONSUMED} if the credit was already consumed.
     */
    CreditConsumptionRecord consumeOnce(CreditConsumptionClaim claim);

    /** Read-only check returning {@code true} iff {@code (tenantId, creditRef)} is already consumed. */
    boolean isConsumed(String tenantId, String creditRef);

    /** Read-only lookup of an existing consumption record for audit/conflict diagnostics. */
    Optional<CreditConsumptionRecord> findConsumption(String tenantId, String creditRef);
}
