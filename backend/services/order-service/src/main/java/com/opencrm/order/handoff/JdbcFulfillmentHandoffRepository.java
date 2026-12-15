package com.opencrm.order.handoff;

import com.opencrm.order.handoff.FulfillmentHandoffDtos.DeliveryModel;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.DownstreamHandoffEffect;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.FulfillmentSkuMapping;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure {@link JdbcTemplate} persistence for {@code orders.fulfillment_sku_mappings} and
 * {@code orders.fulfillment_handoff_effects} (DRG-315 A8.2 / V1_9).
 */
@Repository
public class JdbcFulfillmentHandoffRepository implements FulfillmentHandoffRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcFulfillmentHandoffRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    @Override
    public FulfillmentSkuMapping saveMapping(FulfillmentSkuMapping mapping) {
        Objects.requireNonNull(mapping, "mapping must not be null");
        UUID id = mapping.id() != null ? mapping.id() : UUID.randomUUID();
        Instant createdAt = (mapping.createdAt() != null ? mapping.createdAt() : Instant.now())
                .truncatedTo(ChronoUnit.MICROS);

        jdbcTemplate.update(
                """
                INSERT INTO orders.fulfillment_sku_mappings (
                    id, tenant_id, sku_code, delivery_model, target_system, fulfillment_template, active, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, sku_code) DO UPDATE SET
                    delivery_model = EXCLUDED.delivery_model,
                    target_system = EXCLUDED.target_system,
                    fulfillment_template = EXCLUDED.fulfillment_template,
                    active = EXCLUDED.active
                """,
                id,
                mapping.tenantId(),
                mapping.skuCode(),
                mapping.deliveryModel().name(),
                mapping.targetSystem(),
                mapping.fulfillmentTemplate(),
                mapping.active(),
                Timestamp.from(createdAt)
        );
        return findMapping(mapping.tenantId(), mapping.skuCode())
                .orElse(new FulfillmentSkuMapping(
                        id,
                        mapping.tenantId(),
                        mapping.skuCode(),
                        mapping.deliveryModel(),
                        mapping.targetSystem(),
                        mapping.fulfillmentTemplate(),
                        mapping.active(),
                        createdAt));
    }

    @Override
    public Optional<FulfillmentSkuMapping> findActiveMapping(String tenantId, String skuCode) {
        List<FulfillmentSkuMapping> rows = jdbcTemplate.query(
                """
                SELECT id, tenant_id, sku_code, delivery_model, target_system, fulfillment_template, active, created_at
                FROM orders.fulfillment_sku_mappings
                WHERE tenant_id = ? AND sku_code = ? AND active = TRUE
                """,
                MAPPING_ROW_MAPPER,
                tenantId,
                skuCode
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Override
    public DownstreamHandoffEffect recordEffectIfAbsent(
            String tenantId,
            UUID orderId,
            String skuCode,
            String targetSystem,
            String businessKey,
            String payloadDigest,
            Instant now) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        Instant effectiveNow = (now != null ? now : Instant.now()).truncatedTo(ChronoUnit.MICROS);
        UUID effectId = UUID.randomUUID();
        Timestamp ts = Timestamp.from(effectiveNow);

        int inserted = jdbcTemplate.update(
                """
                INSERT INTO orders.fulfillment_handoff_effects (
                    id, tenant_id, order_id, sku_code, target_system, business_key, payload_digest,
                    replay_count, created_at, last_replayed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
                ON CONFLICT (tenant_id, target_system, business_key) DO NOTHING
                """,
                effectId,
                tenantId,
                orderId,
                skuCode,
                targetSystem,
                businessKey,
                payloadDigest,
                ts,
                ts
        );

        if (inserted == 1) {
            return new DownstreamHandoffEffect(
                    effectId,
                    tenantId,
                    orderId,
                    skuCode,
                    targetSystem,
                    businessKey,
                    payloadDigest,
                    1,
                    false,
                    effectiveNow,
                    effectiveNow
            );
        }

        jdbcTemplate.update(
                """
                UPDATE orders.fulfillment_handoff_effects
                SET replay_count = replay_count + 1,
                    last_replayed_at = ?
                WHERE tenant_id = ? AND target_system = ? AND business_key = ?
                """,
                ts,
                tenantId,
                targetSystem,
                businessKey
        );

        List<DownstreamHandoffEffect> rows = jdbcTemplate.query(
                """
                SELECT id, tenant_id, order_id, sku_code, target_system, business_key, payload_digest,
                       replay_count, created_at, last_replayed_at
                FROM orders.fulfillment_handoff_effects
                WHERE tenant_id = ? AND target_system = ? AND business_key = ?
                """,
                REPLAYED_EFFECT_ROW_MAPPER,
                tenantId,
                targetSystem,
                businessKey
        );
        if (rows.isEmpty()) {
            throw new IllegalStateException(
                    "Expected existing fulfillment handoff effect after conflict for tenant=" + tenantId
                            + " target=" + targetSystem + " businessKey=" + businessKey);
        }
        return rows.getFirst();
    }

    @Override
    public List<DownstreamHandoffEffect> findEffectsByOrder(String tenantId, UUID orderId) {
        return jdbcTemplate.query(
                """
                SELECT id, tenant_id, order_id, sku_code, target_system, business_key, payload_digest,
                       replay_count, created_at, last_replayed_at
                FROM orders.fulfillment_handoff_effects
                WHERE tenant_id = ? AND order_id = ?
                ORDER BY created_at ASC, id ASC
                """,
                STORED_EFFECT_ROW_MAPPER,
                tenantId,
                orderId
        );
    }

    @Override
    public int countEffectsByTargetAndBusinessKey(String tenantId, String targetSystem, String businessKey) {
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM orders.fulfillment_handoff_effects
                WHERE tenant_id = ? AND target_system = ? AND business_key = ?
                """,
                Integer.class,
                tenantId,
                targetSystem,
                businessKey
        );
        return count == null ? 0 : count;
    }

    private Optional<FulfillmentSkuMapping> findMapping(String tenantId, String skuCode) {
        List<FulfillmentSkuMapping> rows = jdbcTemplate.query(
                """
                SELECT id, tenant_id, sku_code, delivery_model, target_system, fulfillment_template, active, created_at
                FROM orders.fulfillment_sku_mappings
                WHERE tenant_id = ? AND sku_code = ?
                """,
                MAPPING_ROW_MAPPER,
                tenantId,
                skuCode
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private static final RowMapper<FulfillmentSkuMapping> MAPPING_ROW_MAPPER = (rs, rowNum) ->
            new FulfillmentSkuMapping(
                    rs.getObject("id", UUID.class),
                    rs.getString("tenant_id"),
                    rs.getString("sku_code"),
                    DeliveryModel.valueOf(rs.getString("delivery_model")),
                    rs.getString("target_system"),
                    rs.getString("fulfillment_template"),
                    rs.getBoolean("active"),
                    toInstant(rs, "created_at")
            );

    private static final RowMapper<DownstreamHandoffEffect> REPLAYED_EFFECT_ROW_MAPPER = (rs, rowNum) ->
            mapEffect(rs, true);

    private static final RowMapper<DownstreamHandoffEffect> STORED_EFFECT_ROW_MAPPER = (rs, rowNum) ->
            mapEffect(rs, rs.getInt("replay_count") > 1);

    private static DownstreamHandoffEffect mapEffect(ResultSet rs, boolean deduplicatedReplay) throws SQLException {
        return new DownstreamHandoffEffect(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("order_id", UUID.class),
                rs.getString("sku_code"),
                rs.getString("target_system"),
                rs.getString("business_key"),
                rs.getString("payload_digest"),
                rs.getInt("replay_count"),
                deduplicatedReplay,
                toInstant(rs, "created_at"),
                toInstant(rs, "last_replayed_at")
        );
    }

    private static Instant toInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
