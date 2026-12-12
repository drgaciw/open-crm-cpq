package com.opencrm.order.licence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence for {@code orders.licence_rules} and {@code orders.order_licence_determinations} (DRG-495).
 */
public class JdbcLicenceDeterminationRepository implements LicenceDeterminationRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcLicenceDeterminationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    @Override
    public List<LicenceRule> findActiveRules(String tenantId) {
        return jdbcTemplate.query(
                """
                SELECT id, tenant_id, rule_code, eccn_pattern, classification_code,
                       destination_country, end_use, licence_type, authority, explanation,
                       priority, active, created_at
                FROM orders.licence_rules
                WHERE tenant_id = ? AND active = TRUE
                ORDER BY priority ASC, rule_code ASC
                """,
                RULE_ROW_MAPPER,
                tenantId
        );
    }

    @Override
    public LicenceRule saveRule(LicenceRule rule) {
        jdbcTemplate.update(
                """
                INSERT INTO orders.licence_rules (
                    id, tenant_id, rule_code, eccn_pattern, classification_code,
                    destination_country, end_use, licence_type, authority, explanation,
                    priority, active, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, rule_code) DO UPDATE SET
                    eccn_pattern = EXCLUDED.eccn_pattern,
                    classification_code = EXCLUDED.classification_code,
                    destination_country = EXCLUDED.destination_country,
                    end_use = EXCLUDED.end_use,
                    licence_type = EXCLUDED.licence_type,
                    authority = EXCLUDED.authority,
                    explanation = EXCLUDED.explanation,
                    priority = EXCLUDED.priority,
                    active = EXCLUDED.active
                """,
                rule.id(),
                rule.tenantId(),
                rule.ruleCode(),
                rule.eccnPattern(),
                rule.classificationCode(),
                rule.destinationCountry(),
                rule.endUse(),
                rule.licenceType(),
                rule.authority(),
                rule.explanation(),
                rule.priority(),
                rule.active(),
                Timestamp.from(rule.createdAt())
        );
        return rule;
    }

    @Override
    public OrderLicenceDetermination upsertDetermination(OrderLicenceDetermination d) {
        jdbcTemplate.update(
                """
                INSERT INTO orders.order_licence_determinations (
                    id, tenant_id, order_id, saga_id, destination_country, classification_code, eccn,
                    status, matched_rule_code, licence_type, authority, explanation,
                    licence_reference, cleared_by, determined_at, cleared_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, order_id) DO UPDATE SET
                    saga_id = EXCLUDED.saga_id,
                    destination_country = EXCLUDED.destination_country,
                    classification_code = EXCLUDED.classification_code,
                    eccn = EXCLUDED.eccn,
                    status = EXCLUDED.status,
                    matched_rule_code = EXCLUDED.matched_rule_code,
                    licence_type = EXCLUDED.licence_type,
                    authority = EXCLUDED.authority,
                    explanation = EXCLUDED.explanation,
                    licence_reference = EXCLUDED.licence_reference,
                    cleared_by = EXCLUDED.cleared_by,
                    determined_at = EXCLUDED.determined_at,
                    cleared_at = EXCLUDED.cleared_at
                """,
                d.id(),
                d.tenantId(),
                d.orderId(),
                d.sagaId(),
                d.destinationCountry(),
                d.classificationCode(),
                d.eccn(),
                d.status().name(),
                d.matchedRuleCode(),
                d.licenceType(),
                d.authority(),
                d.explanation(),
                d.licenceReference(),
                d.clearedBy(),
                Timestamp.from(d.determinedAt()),
                d.clearedAt() == null ? null : Timestamp.from(d.clearedAt())
        );
        return findByTenantAndOrderId(d.tenantId(), d.orderId()).orElse(d);
    }

    @Override
    public Optional<OrderLicenceDetermination> findByTenantAndOrderId(String tenantId, UUID orderId) {
        List<OrderLicenceDetermination> rows = jdbcTemplate.query(
                """
                SELECT id, tenant_id, order_id, saga_id, destination_country, classification_code, eccn,
                       status, matched_rule_code, licence_type, authority, explanation,
                       licence_reference, cleared_by, determined_at, cleared_at
                FROM orders.order_licence_determinations
                WHERE tenant_id = ? AND order_id = ?
                """,
                DETERMINATION_ROW_MAPPER,
                tenantId,
                orderId
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Override
    public OrderLicenceDetermination markCleared(
            String tenantId,
            UUID orderId,
            String licenceReference,
            String clearedBy,
            Instant clearedAt) {
        int updated = jdbcTemplate.update(
                """
                UPDATE orders.order_licence_determinations
                SET status = 'CLEARED_BY_LICENCE',
                    licence_reference = ?,
                    cleared_by = ?,
                    cleared_at = ?
                WHERE tenant_id = ? AND order_id = ?
                """,
                licenceReference,
                clearedBy,
                Timestamp.from(clearedAt),
                tenantId,
                orderId
        );
        if (updated != 1) {
            throw new LicenceDeterminationNotFoundException(orderId);
        }
        return findByTenantAndOrderId(tenantId, orderId)
                .orElseThrow(() -> new LicenceDeterminationNotFoundException(orderId));
    }

    private static final RowMapper<LicenceRule> RULE_ROW_MAPPER = (rs, rowNum) -> new LicenceRule(
            rs.getObject("id", UUID.class),
            rs.getString("tenant_id"),
            rs.getString("rule_code"),
            rs.getString("eccn_pattern"),
            rs.getString("classification_code"),
            rs.getString("destination_country"),
            rs.getString("end_use"),
            rs.getString("licence_type"),
            rs.getString("authority"),
            rs.getString("explanation"),
            rs.getInt("priority"),
            rs.getBoolean("active"),
            toInstant(rs, "created_at")
    );

    private static final RowMapper<OrderLicenceDetermination> DETERMINATION_ROW_MAPPER = (rs, rowNum) ->
            new OrderLicenceDetermination(
                    rs.getObject("id", UUID.class),
                    rs.getString("tenant_id"),
                    rs.getObject("order_id", UUID.class),
                    rs.getObject("saga_id", UUID.class),
                    rs.getString("destination_country"),
                    rs.getString("classification_code"),
                    rs.getString("eccn"),
                    LicenceDeterminationStatus.valueOf(rs.getString("status")),
                    rs.getString("matched_rule_code"),
                    rs.getString("licence_type"),
                    rs.getString("authority"),
                    rs.getString("explanation"),
                    rs.getString("licence_reference"),
                    rs.getString("cleared_by"),
                    toInstant(rs, "determined_at"),
                    toInstant(rs, "cleared_at")
            );

    private static Instant toInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
