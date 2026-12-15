package com.opencrm.order.handoff;

import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.CandidateSkuCheckItem;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.DeliveryModel;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.DownstreamHandoffEffect;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.FulfillmentSkuMapping;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.OrderHandoffLine;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.OrderHandoffOutcome;
import com.opencrm.order.handoff.FulfillmentHandoffDtos.PrePromotionFulfillmentCheckResult;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-315 A8.2: fulfillment mapping pre-promotion gate, fail-closed UNMAPPED_PRODUCT hold, and 3x replay idempotency")
class FulfillmentHandoffGateServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    private MutableClock clock;
    private InMemoryFulfillmentHandoffRepository handoffRepository;
    private OrderRepository orderRepository;
    private QuoteToRevenueSagaEngine sagaEngine;
    private FulfillmentHandoffGateService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-15T12:00:00Z"));
        handoffRepository = new InMemoryFulfillmentHandoffRepository();
        orderRepository = mock(OrderRepository.class);
        sagaEngine = mock(QuoteToRevenueSagaEngine.class);
        service = new FulfillmentHandoffGateService(handoffRepository, orderRepository, sagaEngine, clock);
    }

    @Test
    @DisplayName("A8.2 pre-promotion: sellable SaaS and on-prem SKUs without active mapping block candidate with MISSING_FULFILLMENT_MAPPING; mapped SKUs pass")
    void prePromotionBlocksUnmappedSellableSkusAndPassesOnceMapped() {
        // Inactive mapping must NOT satisfy pre-promotion gate
        handoffRepository.saveMapping(mapping(TENANT_A, "SKU-ONPREM-01", DeliveryModel.ON_PREM,
                "LICENCE_PORTAL", "tpl-onprem-v1", false));
        // Active mapping for one sellable SKU
        handoffRepository.saveMapping(mapping(TENANT_A, "SKU-HYBRID-OK", DeliveryModel.HYBRID,
                "HYBRID_ORCHESTRATOR", "tpl-hybrid-v1", true));

        List<CandidateSkuCheckItem> candidateItems = List.of(
                new CandidateSkuCheckItem("SKU-SAAS-MISSING", DeliveryModel.SAAS, true),
                new CandidateSkuCheckItem("SKU-ONPREM-01", DeliveryModel.ON_PREM, true),
                new CandidateSkuCheckItem("SKU-HYBRID-OK", DeliveryModel.HYBRID, true),
                new CandidateSkuCheckItem("SKU-INTERNAL-NONSELLABLE", DeliveryModel.SAAS, false)
        );

        PrePromotionFulfillmentCheckResult blocked = service.verifyPrePromotionMappings(
                TENANT_A, "rel-2026-12-rc1", candidateItems);

        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.tenantId()).isEqualTo(TENANT_A);
        assertThat(blocked.candidateReleaseId()).isEqualTo("rel-2026-12-rc1");
        assertThat(blocked.failureCode()).isEqualTo(FulfillmentHandoffGateService.FAIL_MISSING_FULFILLMENT_MAPPING);
        assertThat(blocked.missingSkuCodes()).containsExactly("SKU-ONPREM-01", "SKU-SAAS-MISSING");
        assertThat(blocked.message()).contains("SKU-ONPREM-01").contains("SKU-SAAS-MISSING");

        // Now map both missing sellable SKUs as active and re-verify
        handoffRepository.saveMapping(mapping(TENANT_A, "SKU-SAAS-MISSING", DeliveryModel.SAAS,
                "SAAS_PROVISIONER", "tpl-saas-v2", true));
        handoffRepository.saveMapping(mapping(TENANT_A, "SKU-ONPREM-01", DeliveryModel.ON_PREM,
                "LICENCE_PORTAL", "tpl-onprem-v2", true));

        PrePromotionFulfillmentCheckResult passed = service.verifyPrePromotionMappings(
                TENANT_A, "rel-2026-12-rc1", candidateItems);

        assertThat(passed.passed()).isTrue();
        assertThat(passed.missingSkuCodes()).isEmpty();
        assertThat(passed.failureCode()).isNull();
    }

    @Test
    @DisplayName("A8.2 runtime fail-closed: unmapped product places order and saga ON_HOLD (UNMAPPED_PRODUCT) with ZERO downstream effects even if another line is mapped")
    void runtimeUnmappedProductPlacesOrderAndSagaOnHoldWithZeroEffects() {
        handoffRepository.saveMapping(mapping(TENANT_A, "SKU-SAAS-MAPPED", DeliveryModel.SAAS,
                "SAAS_PROVISIONER", "tpl-saas-std", true));

        UUID orderId = UUID.randomUUID();
        UUID sagaId = UUID.randomUUID();
        Order submittedOrder = order(orderId, TENANT_A, OrderState.DECOMPOSED, null, null, 3L);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(submittedOrder));
        when(orderRepository.updateWithOptimisticLock(any(Order.class), eq(3L)))
                .thenAnswer(inv -> inv.getArgument(0));

        OrderHandoffOutcome outcome = service.handoffOrder(
                TENANT_A,
                orderId,
                sagaId,
                List.of(
                        new OrderHandoffLine("SKU-SAAS-MAPPED", DeliveryModel.SAAS, "bkey-mapped-1", "sha256:aaa"),
                        new OrderHandoffLine("SKU-ONPREM-UNMAPPED", DeliveryModel.ON_PREM, "bkey-unmapped-2", "sha256:bbb")
                )
        );

        assertThat(outcome.held()).isTrue();
        assertThat(outcome.orderId()).isEqualTo(orderId);
        assertThat(outcome.orderState()).isEqualTo(OrderState.ON_HOLD);
        assertThat(outcome.holdReason()).isEqualTo(OrderHoldReason.UNMAPPED_PRODUCT);
        assertThat(outcome.sagaHoldReason()).isEqualTo(SagaHoldReason.UNMAPPED_PRODUCT);
        assertThat(outcome.unmappedSkus()).containsExactly("SKU-ONPREM-UNMAPPED");
        assertThat(outcome.emittedEffects()).isEmpty();
        assertThat(outcome.newEffectsCreatedCount()).isZero();

        // Atomic fail-closed: mapped line must NOT have emitted any downstream effect
        assertThat(handoffRepository.findEffectsByOrder(TENANT_A, orderId)).isEmpty();
        assertThat(handoffRepository.countEffectsByTargetAndBusinessKey(
                TENANT_A, "SAAS_PROVISIONER", "bkey-mapped-1")).isZero();

        // Order persisted ON_HOLD with UNMAPPED_PRODUCT and preHoldState preserved
        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).updateWithOptimisticLock(orderCaptor.capture(), eq(3L));
        Order updated = orderCaptor.getValue();
        assertThat(updated.state()).isEqualTo(OrderState.ON_HOLD);
        assertThat(updated.holdReason()).isEqualTo(OrderHoldReason.UNMAPPED_PRODUCT);
        assertThat(updated.preHoldState()).isEqualTo(OrderState.DECOMPOSED);
        assertThat(updated.updatedAt()).isEqualTo(clock.instant());

        // Saga placed ON_HOLD with UNMAPPED_PRODUCT
        verify(sagaEngine).placeHold(
                eq(sagaId),
                eq(TENANT_A),
                eq(SagaHoldReason.UNMAPPED_PRODUCT),
                eq("fulfillment-handoff-gate"),
                contains("SKU-ONPREM-UNMAPPED"));
    }

    @Test
    @DisplayName("A8.2 idempotent 3x replay: replaying valid handoff 3 times yields strictly 1 effect per (targetSystem, businessKey) with replayCount 1 -> 2 -> 3")
    void replayingValidOrderHandoffThreeTimesProducesStrictlyOneEffectPerBusinessKey() {
        handoffRepository.saveMapping(mapping(TENANT_A, "SKU-SAAS-CORE", DeliveryModel.SAAS,
                "SAAS_PROVISIONER", "tpl-saas-core", true));

        UUID orderId = UUID.randomUUID();
        List<OrderHandoffLine> lines = List.of(
                new OrderHandoffLine("SKU-SAAS-CORE", DeliveryModel.SAAS, "ord-100-line-1", "sha256:digest-1")
        );

        Instant t1 = clock.instant();
        OrderHandoffOutcome first = service.handoffOrder(TENANT_A, orderId, null, lines);
        assertThat(first.held()).isFalse();
        assertThat(first.orderState()).isEqualTo(OrderState.IN_FULFILLMENT);
        assertThat(first.holdReason()).isNull();
        assertThat(first.sagaHoldReason()).isNull();
        assertThat(first.unmappedSkus()).isEmpty();
        assertThat(first.newEffectsCreatedCount()).isEqualTo(1);
        assertThat(first.emittedEffects()).hasSize(1);
        DownstreamHandoffEffect effect1 = first.emittedEffects().getFirst();
        assertThat(effect1.targetSystem()).isEqualTo("SAAS_PROVISIONER");
        assertThat(effect1.businessKey()).isEqualTo("ord-100-line-1");
        assertThat(effect1.replayCount()).isEqualTo(1);
        assertThat(effect1.deduplicatedReplay()).isFalse();
        assertThat(effect1.createdAt()).isEqualTo(t1);
        assertThat(effect1.lastReplayedAt()).isEqualTo(t1);

        clock.advance(Duration.ofSeconds(15));
        Instant t2 = clock.instant();
        OrderHandoffOutcome second = service.handoffOrder(TENANT_A, orderId, null, lines);
        assertThat(second.held()).isFalse();
        assertThat(second.newEffectsCreatedCount()).isZero();
        assertThat(second.emittedEffects()).hasSize(1);
        DownstreamHandoffEffect effect2 = second.emittedEffects().getFirst();
        assertThat(effect2.effectId()).isEqualTo(effect1.effectId());
        assertThat(effect2.replayCount()).isEqualTo(2);
        assertThat(effect2.deduplicatedReplay()).isTrue();
        assertThat(effect2.createdAt()).isEqualTo(t1);
        assertThat(effect2.lastReplayedAt()).isEqualTo(t2);

        clock.advance(Duration.ofSeconds(30));
        Instant t3 = clock.instant();
        OrderHandoffOutcome third = service.handoffOrder(TENANT_A, orderId, null, lines);
        assertThat(third.held()).isFalse();
        assertThat(third.newEffectsCreatedCount()).isZero();
        assertThat(third.emittedEffects()).hasSize(1);
        DownstreamHandoffEffect effect3 = third.emittedEffects().getFirst();
        assertThat(effect3.effectId()).isEqualTo(effect1.effectId());
        assertThat(effect3.replayCount()).isEqualTo(3);
        assertThat(effect3.deduplicatedReplay()).isTrue();
        assertThat(effect3.createdAt()).isEqualTo(t1);
        assertThat(effect3.lastReplayedAt()).isEqualTo(t3);

        assertThat(handoffRepository.countEffectsByTargetAndBusinessKey(
                TENANT_A, "SAAS_PROVISIONER", "ord-100-line-1")).isEqualTo(1);
        assertThat(handoffRepository.findEffectsByOrder(TENANT_A, orderId))
                .singleElement()
                .satisfies(stored -> {
                    assertThat(stored.effectId()).isEqualTo(effect1.effectId());
                    assertThat(stored.replayCount()).isEqualTo(3);
                });
        verifyNoInteractions(sagaEngine);
    }

    @Test
    @DisplayName("Strict tenant isolation: Tenant A mappings do not authorize Tenant B, cross-tenant orders are never mutated, and identical business keys stay tenant-isolated")
    void strictTenantIsolationForMappingsOrdersAndEffects() {
        handoffRepository.saveMapping(mapping(TENANT_A, "SKU-SHARED-CODE", DeliveryModel.SAAS,
                "SAAS_PROVISIONER", "tpl-a", true));

        // Tenant B cannot pass pre-promotion using Tenant A's mapping
        PrePromotionFulfillmentCheckResult tenantBCheck = service.verifyPrePromotionMappings(
                TENANT_B,
                "rel-b-1",
                List.of(new CandidateSkuCheckItem("SKU-SHARED-CODE", DeliveryModel.SAAS, true))
        );
        assertThat(tenantBCheck.passed()).isFalse();
        assertThat(tenantBCheck.failureCode())
                .isEqualTo(FulfillmentHandoffGateService.FAIL_MISSING_FULFILLMENT_MAPPING);
        assertThat(tenantBCheck.missingSkuCodes()).containsExactly("SKU-SHARED-CODE");

        // Tenant B runtime handoff fails closed AND must NOT mutate an order owned by Tenant A
        UUID tenantAOrderId = UUID.randomUUID();
        when(orderRepository.findById(tenantAOrderId))
                .thenReturn(Optional.of(order(tenantAOrderId, TENANT_A, OrderState.SUBMITTED, null, null, 1L)));

        OrderHandoffOutcome tenantBHeld = service.handoffOrder(
                TENANT_B,
                tenantAOrderId,
                null,
                List.of(new OrderHandoffLine("SKU-SHARED-CODE", DeliveryModel.SAAS, "shared-bkey-1", "sha256:x"))
        );
        assertThat(tenantBHeld.held()).isTrue();
        assertThat(tenantBHeld.holdReason()).isEqualTo(OrderHoldReason.UNMAPPED_PRODUCT);
        verify(orderRepository, never()).updateWithOptimisticLock(any(Order.class), anyLong());

        // Once Tenant B registers its own mapping, identical (targetSystem, businessKey) stays isolated per tenant
        handoffRepository.saveMapping(mapping(TENANT_B, "SKU-SHARED-CODE", DeliveryModel.SAAS,
                "SAAS_PROVISIONER", "tpl-b", true));

        UUID orderA = UUID.randomUUID();
        UUID orderB = UUID.randomUUID();
        OrderHandoffLine sharedKeyLine = new OrderHandoffLine(
                "SKU-SHARED-CODE", DeliveryModel.SAAS, "shared-bkey-1", "sha256:payload");

        OrderHandoffOutcome outcomeA = service.handoffOrder(TENANT_A, orderA, null, List.of(sharedKeyLine));
        OrderHandoffOutcome outcomeB = service.handoffOrder(TENANT_B, orderB, null, List.of(sharedKeyLine));

        assertThat(outcomeA.newEffectsCreatedCount()).isEqualTo(1);
        assertThat(outcomeB.newEffectsCreatedCount()).isEqualTo(1);
        assertThat(outcomeA.emittedEffects().getFirst().effectId())
                .isNotEqualTo(outcomeB.emittedEffects().getFirst().effectId());
        assertThat(outcomeA.emittedEffects().getFirst().replayCount()).isEqualTo(1);
        assertThat(outcomeB.emittedEffects().getFirst().replayCount()).isEqualTo(1);
        assertThat(handoffRepository.countEffectsByTargetAndBusinessKey(
                TENANT_A, "SAAS_PROVISIONER", "shared-bkey-1")).isEqualTo(1);
        assertThat(handoffRepository.countEffectsByTargetAndBusinessKey(
                TENANT_B, "SAAS_PROVISIONER", "shared-bkey-1")).isEqualTo(1);
        assertThat(handoffRepository.findEffectsByOrder(TENANT_A, orderB)).isEmpty();
        assertThat(handoffRepository.findEffectsByOrder(TENANT_B, orderA)).isEmpty();
    }

    private FulfillmentSkuMapping mapping(
            String tenantId,
            String skuCode,
            DeliveryModel deliveryModel,
            String targetSystem,
            String template,
            boolean active) {
        return new FulfillmentSkuMapping(
                UUID.randomUUID(),
                tenantId,
                skuCode,
                deliveryModel,
                targetSystem,
                template,
                active,
                clock.instant());
    }

    private Order order(
            UUID id,
            String tenantId,
            OrderState state,
            OrderHoldReason holdReason,
            OrderState preHoldState,
            long version) {
        return new Order(
                id,
                tenantId,
                OrderSourceType.QUOTE,
                "Q-" + id.toString().substring(0, 8),
                0,
                "cust-1",
                "USD",
                new BigDecimal("1000.00"),
                state,
                holdReason,
                preHoldState,
                version,
                clock.instant(),
                clock.instant(),
                null,
                null);
    }

    private static final class InMemoryFulfillmentHandoffRepository implements FulfillmentHandoffRepository {

        private final Map<String, FulfillmentSkuMapping> mappings = new HashMap<>();
        private final Map<String, DownstreamHandoffEffect> effects = new HashMap<>();

        @Override
        public FulfillmentSkuMapping saveMapping(FulfillmentSkuMapping mapping) {
            mappings.put(mappingKey(mapping.tenantId(), mapping.skuCode()), mapping);
            return mapping;
        }

        @Override
        public Optional<FulfillmentSkuMapping> findActiveMapping(String tenantId, String skuCode) {
            FulfillmentSkuMapping existing = mappings.get(mappingKey(tenantId, skuCode));
            if (existing == null || !existing.active()) {
                return Optional.empty();
            }
            return Optional.of(existing);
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
            String key = effectKey(tenantId, targetSystem, businessKey);
            DownstreamHandoffEffect existing = effects.get(key);
            if (existing == null) {
                DownstreamHandoffEffect created = new DownstreamHandoffEffect(
                        UUID.randomUUID(),
                        tenantId,
                        orderId,
                        skuCode,
                        targetSystem,
                        businessKey,
                        payloadDigest,
                        1,
                        false,
                        now,
                        now);
                effects.put(key, created);
                return created;
            }
            DownstreamHandoffEffect replayed = new DownstreamHandoffEffect(
                    existing.effectId(),
                    existing.tenantId(),
                    existing.orderId(),
                    existing.skuCode(),
                    existing.targetSystem(),
                    existing.businessKey(),
                    existing.payloadDigest(),
                    existing.replayCount() + 1,
                    true,
                    existing.createdAt(),
                    now);
            effects.put(key, replayed);
            return replayed;
        }

        @Override
        public List<DownstreamHandoffEffect> findEffectsByOrder(String tenantId, UUID orderId) {
            return effects.values().stream()
                    .filter(e -> e.tenantId().equals(tenantId) && e.orderId().equals(orderId))
                    .sorted(Comparator.comparing(DownstreamHandoffEffect::createdAt)
                            .thenComparing(DownstreamHandoffEffect::effectId))
                    .toList();
        }

        @Override
        public int countEffectsByTargetAndBusinessKey(String tenantId, String targetSystem, String businessKey) {
            return effects.containsKey(effectKey(tenantId, targetSystem, businessKey)) ? 1 : 0;
        }

        private static String mappingKey(String tenantId, String skuCode) {
            return tenantId + "|" + skuCode;
        }

        private static String effectKey(String tenantId, String targetSystem, String businessKey) {
            return tenantId + "|" + targetSystem + "|" + businessKey;
        }
    }
}
