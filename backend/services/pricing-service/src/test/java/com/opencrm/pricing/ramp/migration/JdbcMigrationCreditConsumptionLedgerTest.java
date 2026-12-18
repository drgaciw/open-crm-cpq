package com.opencrm.pricing.ramp.migration;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger.CreditConsumptionClaim;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger.CreditConsumptionRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link JdbcMigrationCreditConsumptionLedger} verifying atomic conditional insert
 * (zero PostgreSQL 25P02 aborted-transaction follow-up SELECT after SQL error), closed channel enum,
 * V23 identifier length bounds, and forbidden generic actor rejection.
 */
@Tag("unit")
@DisplayName("JdbcMigrationCreditConsumptionLedger validation and 25P02 safety tests")
class JdbcMigrationCreditConsumptionLedgerTest {

    private static final Instant FIXED = Instant.parse("2026-12-15T18:00:00Z");

    @Test
    @DisplayName("ON CONFLICT DO NOTHING returning 0 throws 409 and safely reads diagnostic detail without aborting tx")
    @SuppressWarnings("unchecked")
    void conditionalInsertZeroRowsThrows409WithDiagnosticDetail() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);
        CreditConsumptionRecord existing = new CreditConsumptionRecord(
                UUID.randomUUID(), "tenant-a", "CRED-1", "CTR-SRC", "CTR-TGT",
                new BigDecimal("3500.00"), "USD",
                MigrationCreditConsumptionLedger.CHANNEL_IMMEDIATE_CONVERSION, "oid-1", FIXED);
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any()))
                .thenReturn(List.of(existing));

        JdbcMigrationCreditConsumptionLedger ledger = new JdbcMigrationCreditConsumptionLedger(
                jdbc, Clock.fixed(FIXED, ZoneOffset.UTC));

        assertThatThrownBy(() -> ledger.consumeOnce(validClaim()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                    assertThat(ex.getMessage()).contains("CRED-1").contains("IMMEDIATE_CONVERSION").contains("CTR-TGT");
                });
    }

    @Test
    @DisplayName("DataIntegrityViolationException NEVER issues a follow-up SELECT on the potentially aborted PostgreSQL transaction (prevents 25P02)")
    @SuppressWarnings("unchecked")
    void dataIntegrityViolationNeverQueriesAbortedTransaction() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException("duplicate key", new SQLException("dup", "23505")));

        JdbcMigrationCreditConsumptionLedger ledger = new JdbcMigrationCreditConsumptionLedger(
                jdbc, Clock.fixed(FIXED, ZoneOffset.UTC));

        assertThatThrownBy(() -> ledger.consumeOnce(validClaim()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        verify(jdbc, never()).query(anyString(), any(RowMapper.class), any(), any());

        // Non-23505 SQL error maps to 422 without querying the aborted transaction
        JdbcTemplate jdbcCheckErr = mock(JdbcTemplate.class);
        when(jdbcCheckErr.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException("check failed", new SQLException("check", "23514")));
        JdbcMigrationCreditConsumptionLedger checkLedger = new JdbcMigrationCreditConsumptionLedger(
                jdbcCheckErr, Clock.fixed(FIXED, ZoneOffset.UTC));
        assertThatThrownBy(() -> checkLedger.consumeOnce(validClaim()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_INVALID_CREDIT_CLAIM);
                });
        verify(jdbcCheckErr, never()).query(anyString(), any(RowMapper.class), any(), any());
    }

    @Test
    @DisplayName("Validates closed channel enum, V23 128-char identifier lengths, positive amount, currency, and forbidden generic actor before hitting SQL")
    void validatesChannelLengthsAmountCurrencyAndForbiddenActorBeforeJdbc() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcMigrationCreditConsumptionLedger ledger = new JdbcMigrationCreditConsumptionLedger(
                jdbc, Clock.fixed(FIXED, ZoneOffset.UTC));
        String over128 = "X".repeat(129);

        List<CreditConsumptionClaim> invalidClaims = List.of(
                // Unknown channel
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", "TGT",
                        new BigDecimal("100.00"), "USD", "ARBITRARY_CHANNEL", "oid-1"),
                // Oversized tenantId, creditRef, sourceContractId, targetContractId, consumedBy
                new CreditConsumptionClaim(over128, "CRED-1", "SRC", "TGT",
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                new CreditConsumptionClaim("tenant-a", over128, "SRC", "TGT",
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                new CreditConsumptionClaim("tenant-a", "CRED-1", over128, "TGT",
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", over128,
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", "TGT",
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, over128),
                // Zero or negative amount
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", "TGT",
                        BigDecimal.ZERO, "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", "TGT",
                        new BigDecimal("-5.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                // Invalid currency
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", "TGT",
                        new BigDecimal("100.00"), "us", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                // Equal source and target contract IDs
                new CreditConsumptionClaim("tenant-a", "CRED-1", "CTR-SAME", "CTR-SAME",
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-1"),
                // Forbidden generic actor
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", "TGT",
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "SYSTEM"),
                new CreditConsumptionClaim("tenant-a", "CRED-1", "SRC", "TGT",
                        new BigDecimal("100.00"), "USD", MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "service:SYSTEM")
        );

        for (CreditConsumptionClaim bad : invalidClaims) {
            assertThatThrownBy(() -> ledger.consumeOnce(bad))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_INVALID_CREDIT_CLAIM);
                    });
        }
        verifyNoInteractions(jdbc);
    }

    private static CreditConsumptionClaim validClaim() {
        return new CreditConsumptionClaim(
                "tenant-a", "CRED-1", "CTR-SRC", "CTR-TGT",
                new BigDecimal("3500.00"), "USD",
                MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "oid-2");
    }
}
