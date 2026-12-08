package com.opencrm.contract.backfill;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.ApplyResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.CompensateResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.DryRunResult;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.UUID;

/**
 * DRG-566 pure-JDBC legacy amendment history backfill service (strictly separate from {@code V1_8}
 * {@code ContractHeaderBackfill}).
 *
 * <p>Executes ONLY on explicit Admin invocation: contains zero startup runners, zero schedulers,
 * zero JPA entity mutations, zero outbox/event writes, and never advances {@code contracts.last_executed_seq}.</p>
 */
@Service
public class AmendmentHistoryBackfillService {

    public static final String MARKER = "V1_37_HISTORY_BACKFILL";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String DRY_RUN_CONFIRMATION_REQUIRED = "DRY_RUN_CONFIRMATION_REQUIRED";
    public static final String BACKFILL_COMPENSATE_REFUSED = "BACKFILL_COMPENSATE_REFUSED";

    private static final String SQL_DRY_RUN =
            "SELECT original_candidates, backfilled_candidates, total_candidates "
                    + "FROM amendment_history_backfill_dry_run(?)";
    private static final String SQL_COUNT =
            "SELECT amendment_history_backfill_count(?)";
    private static final String SQL_APPLY =
            "SELECT amendment_history_backfill_apply(?)";
    private static final String SQL_COMPENSATE =
            "SELECT amendment_history_backfill_compensate(?)";

    private final JdbcTemplate jdbcTemplate;

    public AmendmentHistoryBackfillService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public DryRunResult dryRun(UUID tenantId) {
        requireTenant(tenantId);
        DryRunResult result = jdbcTemplate.queryForObject(
                SQL_DRY_RUN,
                (rs, rowNum) -> new DryRunResult(
                        rs.getLong("original_candidates"),
                        rs.getLong("backfilled_candidates"),
                        rs.getLong("total_candidates"),
                        MARKER,
                        false),
                tenantId);
        if (result == null) {
            return new DryRunResult(0L, 0L, 0L, MARKER, false);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public long count(UUID tenantId) {
        requireTenant(tenantId);
        Long total = jdbcTemplate.queryForObject(SQL_COUNT, Long.class, tenantId);
        return total == null ? 0L : total;
    }

    @Transactional
    public ApplyResult apply(UUID tenantId, boolean dryRunConfirmed) {
        requireTenant(tenantId);
        if (!dryRunConfirmed) {
            throw new BusinessException(
                    "dryRunConfirmed=true is required after reviewing dry-run counts before applying history backfill",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    DRY_RUN_CONFIRMATION_REQUIRED);
        }
        Long inserted = jdbcTemplate.queryForObject(SQL_APPLY, Long.class, tenantId);
        long count = inserted == null ? 0L : inserted;
        return new ApplyResult(count, MARKER, count == 0L);
    }

    @Transactional
    public CompensateResult compensate(UUID tenantId) {
        requireTenant(tenantId);
        try {
            Long removed = jdbcTemplate.queryForObject(SQL_COMPENSATE, Long.class, tenantId);
            return new CompensateResult(removed == null ? 0L : removed, MARKER);
        } catch (DataAccessException ex) {
            if (isSqlState(ex, "23514")) {
                throw new BusinessException(
                        "History backfill compensation refused because a backfilled document is referenced",
                        HttpStatus.CONFLICT,
                        BACKFILL_COMPENSATE_REFUSED);
            }
            throw ex;
        }
    }

    private static void requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException(
                    "Authoritative caller tenant is required for history backfill",
                    HttpStatus.FORBIDDEN,
                    TENANT_REQUIRED);
        }
    }

    private static boolean isSqlState(Throwable ex, String sqlState) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx && sqlState.equals(sqlEx.getSQLState())) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
