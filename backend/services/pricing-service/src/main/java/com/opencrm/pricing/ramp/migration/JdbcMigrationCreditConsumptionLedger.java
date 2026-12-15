package com.opencrm.pricing.ramp.migration;

import com.opencrm.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL JDBC implementation of {@link MigrationCreditConsumptionLedger} backed by Flyway V23
 * {@code pricing.migration_credit_consumptions} ({@code uq_migration_credit_consumptions_tenant_ref}).
 */
@Repository
public class JdbcMigrationCreditConsumptionLedger implements MigrationCreditConsumptionLedger {

    private static final String INSERT_SQL = """
            INSERT INTO pricing.migration_credit_consumptions (
                id, tenant_id, credit_ref, source_contract_id, target_contract_id,
                consumed_amount, currency, consumption_channel, consumed_by, consumed_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, credit_ref) DO NOTHING
            """;

    private static final String SELECT_SQL = """
            SELECT id, tenant_id, credit_ref, source_contract_id, target_contract_id,
                   consumed_amount, currency, consumption_channel, consumed_by, consumed_at
            FROM pricing.migration_credit_consumptions
            WHERE tenant_id = ? AND credit_ref = ?
            """;

    private static final RowMapper<CreditConsumptionRecord> ROW_MAPPER = (rs, rowNum) -> new CreditConsumptionRecord(
            rs.getObject("id", UUID.class),
            rs.getString("tenant_id"),
            rs.getString("credit_ref"),
            rs.getString("source_contract_id"),
            rs.getString("target_contract_id"),
            rs.getBigDecimal("consumed_amount"),
            rs.getString("currency"),
            rs.getString("consumption_channel"),
            rs.getString("consumed_by"),
            rs.getTimestamp("consumed_at").toInstant()
    );

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    @Autowired
    public JdbcMigrationCreditConsumptionLedger(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, Clock.systemUTC());
    }

    JdbcMigrationCreditConsumptionLedger(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public CreditConsumptionRecord consumeOnce(CreditConsumptionClaim claim) {
        MigrationCreditConsumptionLedger.validateClaim(claim);
        UUID id = UUID.randomUUID();
        String tenantId = claim.tenantId().trim();
        String creditRef = claim.creditRef().trim();
        String sourceContractId = claim.sourceContractId().trim();
        String targetContractId = claim.targetContractId().trim();
        String currency = claim.currency().trim();
        String channel = claim.consumptionChannel().trim();
        String consumedBy = claim.consumedBy().trim();
        Instant now = Instant.now(clock);

        int inserted;
        try {
            inserted = jdbcTemplate.update(
                    INSERT_SQL,
                    id,
                    tenantId,
                    creditRef,
                    sourceContractId,
                    targetContractId,
                    claim.consumedAmount(),
                    currency,
                    channel,
                    consumedBy,
                    Timestamp.from(now));
        } catch (DataIntegrityViolationException ex) {
            // Never issue a follow-up SELECT after a SQL error on the same transaction:
            // PostgreSQL marks the transaction aborted (SQLSTATE 25P02) on any raised SQL error.
            if (isUniqueViolation(ex)) {
                throw new BusinessException(
                        "Migration credit '" + creditRef + "' was already consumed",
                        HttpStatus.CONFLICT,
                        ERR_CREDIT_ALREADY_CONSUMED);
            }
            throw new BusinessException(
                    "Invalid migration credit consumption claim",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    ERR_INVALID_CREDIT_CLAIM);
        }

        // Atomic conditional insert (ON CONFLICT DO NOTHING) returned 0 without aborting the transaction.
        if (inserted == 0) {
            throw alreadyConsumed(tenantId, creditRef);
        }
        return new CreditConsumptionRecord(
                id, tenantId, creditRef, sourceContractId, targetContractId,
                claim.consumedAmount(), currency, channel, consumedBy, now);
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
        List<CreditConsumptionRecord> rows = jdbcTemplate.query(
                SELECT_SQL, ROW_MAPPER, tenantId.trim(), creditRef.trim());
        return rows.stream().findFirst();
    }

    private BusinessException alreadyConsumed(String tenantId, String creditRef) {
        Optional<CreditConsumptionRecord> existing = findConsumption(tenantId, creditRef);
        String detail = existing
                .map(rec -> "Migration credit '" + creditRef + "' was already consumed via "
                        + rec.consumptionChannel() + " for target contract " + rec.targetContractId())
                .orElse("Migration credit '" + creditRef + "' was already consumed");
        return new BusinessException(detail, HttpStatus.CONFLICT, ERR_CREDIT_ALREADY_CONSUMED);
    }

    private static boolean isUniqueViolation(Throwable error) {
        Throwable cursor = error;
        while (cursor != null) {
            if (cursor instanceof java.sql.SQLException sqlEx && "23505".equals(sqlEx.getSQLState())) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
