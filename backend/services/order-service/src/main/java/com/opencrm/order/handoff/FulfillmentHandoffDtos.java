package com.opencrm.order.handoff;

import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.saga.model.SagaHoldReason;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTOs for DRG-315 (Catalog A8.2 / BC-18-02) pre-promotion fulfillment mapping checks
 * and idempotent runtime order handoff gating.
 */
public final class FulfillmentHandoffDtos {

    private FulfillmentHandoffDtos() {
    }

    public enum DeliveryModel {
        SAAS,
        ON_PREM,
        HYBRID
    }

    public record FulfillmentSkuMapping(
            UUID id,
            String tenantId,
            String skuCode,
            DeliveryModel deliveryModel,
            String targetSystem,
            String fulfillmentTemplate,
            boolean active,
            Instant createdAt) {
    }

    public record CandidateSkuCheckItem(
            String skuCode,
            DeliveryModel deliveryModel,
            boolean sellable) {
    }

    public record PrePromotionFulfillmentCheckResult(
            String tenantId,
            String candidateReleaseId,
            boolean passed,
            List<String> missingSkuCodes,
            String failureCode,
            String message) {
        public PrePromotionFulfillmentCheckResult {
            missingSkuCodes = missingSkuCodes == null ? List.of() : List.copyOf(missingSkuCodes);
        }
    }

    public record OrderHandoffLine(
            String skuCode,
            DeliveryModel deliveryModel,
            String businessKey,
            String payloadDigest) {
    }

    public record DownstreamHandoffEffect(
            UUID effectId,
            String tenantId,
            UUID orderId,
            String skuCode,
            String targetSystem,
            String businessKey,
            String payloadDigest,
            int replayCount,
            boolean deduplicatedReplay,
            Instant createdAt,
            Instant lastReplayedAt) {
    }

    public record OrderHandoffOutcome(
            UUID orderId,
            OrderState orderState,
            OrderHoldReason holdReason,
            SagaHoldReason sagaHoldReason,
            boolean held,
            List<String> unmappedSkus,
            List<DownstreamHandoffEffect> emittedEffects,
            int newEffectsCreatedCount) {
        public OrderHandoffOutcome {
            unmappedSkus = unmappedSkus == null ? List.of() : List.copyOf(unmappedSkus);
            emittedEffects = emittedEffects == null ? List.of() : List.copyOf(emittedEffects);
        }
    }
}
