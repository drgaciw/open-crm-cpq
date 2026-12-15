package com.opencrm.pricing.ramp.migration;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe in-memory {@link MigrationCreditConsumptionLedger} matching PostgreSQL
 * {@code pricing.migration_credit_consumptions} {@code UNIQUE (tenant_id, credit_ref)} semantics for unit tests.
 */
public final class InMemoryMigrationCreditConsumptionLedger implements MigrationCreditConsumptionLedger {

    private final ConcurrentHashMap<String, CreditConsumptionRecord> store = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryMigrationCreditConsumptionLedger() {
        this(Clock.systemUTC());
    }

    public InMemoryMigrationCreditConsumptionLedger(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public CreditConsumptionRecord consumeOnce(CreditConsumptionClaim claim) {
        validate(claim);
        String key = key(claim.tenantId(), claim.creditRef());
        CreditConsumptionRecord candidate = new CreditConsumptionRecord(
                UUID.randomUUID(),
                claim.tenantId().trim(),
                claim.creditRef().trim(),
                claim.sourceContractId().trim(),
                claim.targetContractId().trim(),
                claim.consumedAmount(),
                claim.currency().trim(),
                claim.consumptionChannel().trim(),
                claim.consumedBy().trim(),
                Instant.now(clock));
        CreditConsumptionRecord existing = store.putIfAbsent(key, candidate);
        if (existing != null) {
            throw new BusinessException(
                    "Migration credit '" + claim.creditRef().trim() + "' was already consumed via "
                            + existing.consumptionChannel() + " for target contract " + existing.targetContractId(),
                    HttpStatus.CONFLICT,
                    ERR_CREDIT_ALREADY_CONSUMED);
        }
        return candidate;
    }

    @Override
    public boolean isConsumed(String tenantId, String creditRef) {
        return findConsumption(tenantId, creditRef).isPresent();
    }

    @Override
    public Optional<CreditConsumptionRecord> findConsumption(String tenantId, String creditRef) {
        if (tenantId == null || tenantId.isBlank() || creditRef == null || creditRef.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(store.get(key(tenantId, creditRef)));
    }

    public int size() {
        return store.size();
    }

    private static String key(String tenantId, String creditRef) {
        return tenantId.trim() + "|" + creditRef.trim();
    }

    private static void validate(CreditConsumptionClaim claim) {
        if (claim == null
                || claim.tenantId() == null || claim.tenantId().isBlank()
                || claim.creditRef() == null || claim.creditRef().isBlank()
                || claim.sourceContractId() == null || claim.sourceContractId().isBlank()
                || claim.targetContractId() == null || claim.targetContractId().isBlank()
                || claim.consumedAmount() == null || claim.consumedAmount().signum() < 0
                || claim.currency() == null || !claim.currency().trim().matches("^[A-Z]{3}$")
                || claim.consumptionChannel() == null || claim.consumptionChannel().isBlank()
                || claim.consumedBy() == null || claim.consumedBy().isBlank()) {
            throw new BusinessException("Invalid migration credit consumption claim",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_MIGRATION_CREDIT_CLAIM");
        }
    }
}
