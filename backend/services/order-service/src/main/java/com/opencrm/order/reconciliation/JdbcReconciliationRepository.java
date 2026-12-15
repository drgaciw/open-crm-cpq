package com.opencrm.order.reconciliation;

import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationEventType;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.StoredReconciliationEvent;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.VarianceCategory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * JDBC persistence for {@code orders.reconciliation_events} (DRG-1062 / Pricing N6).
 */
@Repository
public class JdbcReconciliationRepository implements ReconciliationRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcReconciliationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    @Override
    public boolean insertEventIfAbsent(StoredReconciliationEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        int inserted = jdbcTemplate.update(
                """
                INSERT INTO orders.reconciliation_events (
                    id, tenant_id, reconciliation_key, event_id, event_type, variance_category,
                    amount, currency, service_window_start, service_window_end, due_date,
                    source_reference_id, expected_usage_amount, occurred_at, recorded_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, reconciliation_key, event_id) DO NOTHING
                """,
                event.id(),
                event.tenantId(),
                event.reconciliationKey(),
                event.eventId(),
                event.eventType().name(),
                event.varianceCategory() == null ? null : event.varianceCategory().name(),
                event.amount(),
                event.currency(),
                event.serviceWindowStart() == null ? null : Date.valueOf(event.serviceWindowStart()),
                event.serviceWindowEnd() == null ? null : Date.valueOf(event.serviceWindowEnd()),
                event.dueDate() == null ? null : Date.valueOf(event.dueDate()),
                event.sourceReferenceId(),
                event.expectedUsageAmount(),
                Timestamp.from(event.occurredAt()),
                Timestamp.from(event.recordedAt())
        );
        return inserted > 0;
    }

    @Override
    public List<StoredReconciliationEvent> findEventsByKey(String tenantId, String reconciliationKey) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(reconciliationKey, "reconciliationKey must not be null");
        return jdbcTemplate.query(
                """
                SELECT id, tenant_id, reconciliation_key, event_id, event_type, variance_category,
                       amount, currency, service_window_start, service_window_end, due_date,
                       source_reference_id, expected_usage_amount, occurred_at, recorded_at
                FROM orders.reconciliation_events
                WHERE tenant_id = ? AND reconciliation_key = ?
                ORDER BY event_id ASC
                """,
                EVENT_ROW_MAPPER,
                tenantId,
                reconciliationKey
        );
    }

    private static final RowMapper<StoredReconciliationEvent> EVENT_ROW_MAPPER = (rs, rowNum) -> {
        String varianceCategory = rs.getString("variance_category");
        return new StoredReconciliationEvent(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("reconciliation_key"),
                rs.getString("event_id"),
                ReconciliationEventType.valueOf(rs.getString("event_type")),
                varianceCategory == null ? null : VarianceCategory.valueOf(varianceCategory),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                toLocalDate(rs, "service_window_start"),
                toLocalDate(rs, "service_window_end"),
                toLocalDate(rs, "due_date"),
                rs.getString("source_reference_id"),
                rs.getBigDecimal("expected_usage_amount"),
                toInstant(rs, "occurred_at"),
                toInstant(rs, "recorded_at")
        );
    };

    private static LocalDate toLocalDate(ResultSet rs, String column) throws SQLException {
        Date date = rs.getDate(column);
        return date == null ? null : date.toLocalDate();
    }

    private static Instant toInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
