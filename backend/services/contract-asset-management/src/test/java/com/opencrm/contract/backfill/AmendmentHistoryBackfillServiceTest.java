package com.opencrm.contract.backfill;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.ApplyResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.CompensateResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.DryRunResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-566 pure-JDBC {@link AmendmentHistoryBackfillService}.
 */
@Tag("unit")
@DisplayName("DRG-566 AmendmentHistoryBackfillService pure-JDBC unit tests")
class AmendmentHistoryBackfillServiceTest {

    private static final UUID TENANT_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    @Test
    @DisplayName("dryRun returns candidate counts without performing writes")
    @SuppressWarnings("unchecked")
    void dryRunReturnsCounts() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), any(RowMapper.class), eq(TENANT_ID)))
                .thenReturn(new DryRunResult(3L, 2L, 5L, AmendmentHistoryBackfillService.MARKER, false));

        AmendmentHistoryBackfillService service = new AmendmentHistoryBackfillService(jdbc);
        DryRunResult result = service.dryRun(TENANT_ID);

        assertThat(result.originalCandidates()).isEqualTo(3L);
        assertThat(result.backfilledCandidates()).isEqualTo(2L);
        assertThat(result.totalCandidates()).isEqualTo(5L);
        assertThat(result.marker()).isEqualTo("V1_37_HISTORY_BACKFILL");
        assertThat(result.writesPerformed()).isFalse();
    }

    @Test
    @DisplayName("apply refuses with 422 DRY_RUN_CONFIRMATION_REQUIRED when dryRunConfirmed is false")
    void applyRequiresDryRunConfirmation() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AmendmentHistoryBackfillService service = new AmendmentHistoryBackfillService(jdbc);

        assertThatThrownBy(() -> service.apply(TENANT_ID, false))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentHistoryBackfillService.DRY_RUN_CONFIRMATION_REQUIRED);
                });
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("apply returns inserted count on first run and idempotentNoOp=true on second run")
    void applyReportsFirstRunAndIdempotentNoOp() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq(TENANT_ID)))
                .thenReturn(4L, 0L);

        AmendmentHistoryBackfillService service = new AmendmentHistoryBackfillService(jdbc);
        ApplyResult first = service.apply(TENANT_ID, true);
        ApplyResult second = service.apply(TENANT_ID, true);

        assertThat(first.insertedCount()).isEqualTo(4L);
        assertThat(first.idempotentNoOp()).isFalse();
        assertThat(first.marker()).isEqualTo("V1_37_HISTORY_BACKFILL");

        assertThat(second.insertedCount()).isZero();
        assertThat(second.idempotentNoOp()).isTrue();
    }

    @Test
    @DisplayName("compensate translates PostgreSQL 23514 reference refusal into 409 BACKFILL_COMPENSATE_REFUSED")
    void compensateTranslatesRefusalToConflict() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq(TENANT_ID)))
                .thenReturn(2L)
                .thenThrow(new DataIntegrityViolationException(
                        "refused",
                        new SQLException("history backfill refuses to compensate", "23514")));

        AmendmentHistoryBackfillService service = new AmendmentHistoryBackfillService(jdbc);
        CompensateResult ok = service.compensate(TENANT_ID);
        assertThat(ok.removedCount()).isEqualTo(2L);
        assertThat(ok.marker()).isEqualTo("V1_37_HISTORY_BACKFILL");

        assertThatThrownBy(() -> service.compensate(TENANT_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentHistoryBackfillService.BACKFILL_COMPENSATE_REFUSED);
                });
    }

    @Test
    @DisplayName("null tenant fails closed 403 TENANT_REQUIRED across all operations")
    void nullTenantFailsClosed() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AmendmentHistoryBackfillService service = new AmendmentHistoryBackfillService(jdbc);

        for (Runnable call : new Runnable[]{
                () -> service.dryRun(null),
                () -> service.count(null),
                () -> service.apply(null, true),
                () -> service.compensate(null)
        }) {
            assertThatThrownBy(call::run)
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException be = (BusinessException) ex;
                        assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(be.getErrorCode()).isEqualTo(AmendmentHistoryBackfillService.TENANT_REQUIRED);
                    });
        }
        verifyNoInteractions(jdbc);
    }
}
