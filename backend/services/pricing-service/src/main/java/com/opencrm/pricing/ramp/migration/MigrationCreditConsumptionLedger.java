package com.opencrm.pricing.ramp.migration;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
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
    String ERR_LEDGER_UNAVAILABLE = "MIGRATION_CREDIT_LEDGER_UNAVAILABLE";
    String ERR_IDENTITY_REQUIRED = "MIGRATION_CREDIT_IDENTITY_REQUIRED";
    String ERR_CREDIT_REF_REQUIRED = "MIGRATION_CREDIT_REF_REQUIRED";
    String ERR_SETTLEMENT_FORBIDDEN = "MIGRATION_CREDIT_SETTLEMENT_FORBIDDEN";

    String CHANNEL_IMMEDIATE_CONVERSION = "IMMEDIATE_CONVERSION";
    String CHANNEL_PHASED_MIGRATION = "PHASED_MIGRATION";
    Set<String> ALLOWED_CHANNELS = Set.of(CHANNEL_IMMEDIATE_CONVERSION, CHANNEL_PHASED_MIGRATION);

    int MAX_IDENTIFIER_LENGTH = 128;
    int MAX_CHANNEL_LENGTH = 64;
    String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";

    /** Returns {@code true} when an actor identifier is blank or a forbidden generic system placeholder. */
    static boolean isForbiddenActor(String actorId) {
        if (actorId == null || actorId.isBlank()) {
            return true;
        }
        String trimmed = actorId.trim();
        return FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(trimmed)
                || ("service:" + FORBIDDEN_GENERIC_ACTOR).equalsIgnoreCase(trimmed);
    }

    /** Validates every V23 column width, closed channel enum, amount, currency, and actor rule before SQL execution. */
    static void validateClaim(CreditConsumptionClaim claim) {
        if (claim == null
                || !validIdentifier(claim.tenantId())
                || !validIdentifier(claim.creditRef())
                || !validIdentifier(claim.sourceContractId())
                || !validIdentifier(claim.targetContractId())
                || claim.sourceContractId().trim().equals(claim.targetContractId().trim())
                || !validIdentifier(claim.consumedBy())
                || isForbiddenActor(claim.consumedBy())
                || claim.consumedAmount() == null || claim.consumedAmount().signum() <= 0
                || claim.currency() == null || !claim.currency().trim().matches("^[A-Z]{3}$")
                || claim.consumptionChannel() == null
                || claim.consumptionChannel().trim().length() > MAX_CHANNEL_LENGTH
                || !ALLOWED_CHANNELS.contains(claim.consumptionChannel().trim())) {
            throw new BusinessException("Invalid migration credit consumption claim",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_INVALID_CREDIT_CLAIM);
        }
    }

    private static boolean validIdentifier(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        return value.trim().length() <= MAX_IDENTIFIER_LENGTH;
    }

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
