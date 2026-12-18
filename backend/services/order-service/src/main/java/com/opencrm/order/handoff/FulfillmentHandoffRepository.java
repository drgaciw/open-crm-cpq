package com.opencrm.order.handoff;

import com.opencrm.order.handoff.FulfillmentHandoffDtos.DownstreamHandoffEffect;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.FulfillmentSkuMapping;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence boundary for {@code orders.fulfillment_sku_mappings} and
 * {@code orders.fulfillment_handoff_effects} (DRG-315 A8.2 / V1_9).
 */
public interface FulfillmentHandoffRepository {

    /**
     * Inserts or updates a tenant-scoped SKU fulfillment mapping keyed by {@code (tenant_id, sku_code)}.
     */
    FulfillmentSkuMapping saveMapping(FulfillmentSkuMapping mapping);

    /**
     * Looks up an active mapping for {@code (tenantId, skuCode)}.
     */
    Optional<FulfillmentSkuMapping> findActiveMapping(String tenantId, String skuCode);

    /**
     * Records a downstream fulfillment handoff effect idempotently on {@code (tenant_id, target_system, business_key)}.
     * When an effect already exists for the key, increments {@code replay_count}, updates {@code last_replayed_at},
     * and returns the persisted effect with {@code deduplicatedReplay = true}.
     */
    DownstreamHandoffEffect recordEffectIfAbsent(
            String tenantId,
            UUID orderId,
            String skuCode,
            String targetSystem,
            String businessKey,
            String payloadDigest,
            Instant now);

    /**
     * Lists all downstream fulfillment handoff effects recorded for a tenant's order.
     */
    List<DownstreamHandoffEffect> findEffectsByOrder(String tenantId, UUID orderId);

    /**
     * Counts persisted downstream effects matching {@code (tenantId, targetSystem, businessKey)}.
     */
    int countEffectsByTargetAndBusinessKey(String tenantId, String targetSystem, String businessKey);
}
