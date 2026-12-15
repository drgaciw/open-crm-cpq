package com.opencrm.order.handoff;

import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderHoldReason;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * DRG-315 (Catalog A8.2 / BC-18-02) pre-promotion fulfillment mapping gate and fail-closed
 * idempotent runtime order handoff service.
 *
 * <p>Blocks candidate catalog promotion when any sellable {@link DeliveryModel#SAAS},
 * {@link DeliveryModel#ON_PREM}, or {@link DeliveryModel#HYBRID} SKU lacks an active tenant-scoped
 * mapping in {@code orders.fulfillment_sku_mappings}. At runtime, verifies every line atomically
 * before emitting any downstream effect: any unmapped SKU transitions the order and optional saga
 * to {@code ON_HOLD} with {@code UNMAPPED_PRODUCT} and emits zero downstream effects. Valid handoffs
 * deduplicate idempotently on {@code (tenant_id, target_system, business_key)}.
 */
@Service
public class FulfillmentHandoffGateService {

    public static final String FAIL_MISSING_FULFILLMENT_MAPPING = "MISSING_FULFILLMENT_MAPPING";
    private static final String GATE_ACTOR = "fulfillment-handoff-gate";

    private final FulfillmentHandoffRepository repository;
    @Nullable
    private final OrderRepository orderRepository;
    @Nullable
    private final QuoteToRevenueSagaEngine sagaEngine;
    private final Clock clock;

    @Autowired
    public FulfillmentHandoffGateService(
            FulfillmentHandoffRepository repository,
            ObjectProvider<OrderRepository> orderRepositoryProvider,
            ObjectProvider<QuoteToRevenueSagaEngine> sagaEngineProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                orderRepositoryProvider.getIfAvailable(),
                sagaEngineProvider.getIfAvailable(),
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }

    public FulfillmentHandoffGateService(
            FulfillmentHandoffRepository repository,
            @Nullable OrderRepository orderRepository,
            @Nullable QuoteToRevenueSagaEngine sagaEngine,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.orderRepository = orderRepository;
        this.sagaEngine = sagaEngine;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Verifies that every sellable {@code SAAS}, {@code ON_PREM}, or {@code HYBRID} SKU in a candidate
     * catalog release has an active mapping in {@code orders.fulfillment_sku_mappings}. Non-sellable SKUs
     * are ignored.
     */
    @Transactional(readOnly = true)
    public PrePromotionFulfillmentCheckResult verifyPrePromotionMappings(
            String tenantId,
            String candidateReleaseId,
            List<CandidateSkuCheckItem> items) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        String cleanReleaseId = requireNonBlank(candidateReleaseId, "candidateReleaseId");
        List<CandidateSkuCheckItem> safeItems = items == null ? List.of() : items;

        Set<String> missingSkuCodes = new TreeSet<>();
        for (CandidateSkuCheckItem item : safeItems) {
            if (item == null || !item.sellable()) {
                continue;
            }
            String cleanSku = requireNonBlank(item.skuCode(), "skuCode");
            DeliveryModel deliveryModel = Objects.requireNonNull(
                    item.deliveryModel(),
                    "deliveryModel must not be null for sellable SKU " + cleanSku);
            if (!isGatedDeliveryModel(deliveryModel)) {
                continue;
            }
            Optional<FulfillmentSkuMapping> activeMapping = repository.findActiveMapping(cleanTenant, cleanSku)
                    .filter(FulfillmentSkuMapping::active);
            if (activeMapping.isEmpty()) {
                missingSkuCodes.add(cleanSku);
            }
        }

        if (!missingSkuCodes.isEmpty()) {
            List<String> sortedMissing = List.copyOf(missingSkuCodes);
            return new PrePromotionFulfillmentCheckResult(
                    cleanTenant,
                    cleanReleaseId,
                    false,
                    sortedMissing,
                    FAIL_MISSING_FULFILLMENT_MAPPING,
                    "Candidate release " + cleanReleaseId
                            + " blocked: missing active fulfillment mapping for sellable SKU(s) "
                            + String.join(", ", sortedMissing)
            );
        }

        return new PrePromotionFulfillmentCheckResult(
                cleanTenant,
                cleanReleaseId,
                true,
                List.of(),
                null,
                "All sellable SKUs in candidate release " + cleanReleaseId + " have active fulfillment mappings"
        );
    }

    /**
     * Performs a fail-closed, idempotent order handoff. All lines are validated against active tenant
     * mappings before any downstream effect is written. If any line is unmapped, places the order and
     * optional saga {@code ON_HOLD} with {@code UNMAPPED_PRODUCT} and emits zero downstream effects.
     */
    @Transactional
    public OrderHandoffOutcome handoffOrder(
            String tenantId,
            UUID orderId,
            @Nullable UUID sagaId,
            List<OrderHandoffLine> lines) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(orderId, "orderId must not be null");
        List<OrderHandoffLine> safeLines = lines == null ? List.of() : lines;

        Set<String> unmappedSkus = new TreeSet<>();
        List<ResolvedHandoffLine> resolvedLines = new ArrayList<>(safeLines.size());

        for (OrderHandoffLine line : safeLines) {
            Objects.requireNonNull(line, "line must not be null");
            String cleanSku = requireNonBlank(line.skuCode(), "skuCode");
            String cleanBusinessKey = requireNonBlank(line.businessKey(), "businessKey");
            String cleanPayloadDigest = requireNonBlank(line.payloadDigest(), "payloadDigest");

            Optional<FulfillmentSkuMapping> activeMapping = repository.findActiveMapping(cleanTenant, cleanSku)
                    .filter(FulfillmentSkuMapping::active);
            if (activeMapping.isEmpty()) {
                unmappedSkus.add(cleanSku);
            } else {
                resolvedLines.add(new ResolvedHandoffLine(
                        cleanSku,
                        cleanBusinessKey,
                        cleanPayloadDigest,
                        activeMapping.get()));
            }
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        if (!unmappedSkus.isEmpty()) {
            List<String> sortedUnmapped = List.copyOf(unmappedSkus);
            placeOrderOnHoldIfPresent(cleanTenant, orderId, now);
            if (sagaId != null && sagaEngine != null) {
                String detail = "Unmapped product SKU(s) during fulfillment handoff for order "
                        + orderId + ": " + String.join(", ", sortedUnmapped);
                sagaEngine.placeHold(sagaId, cleanTenant, SagaHoldReason.UNMAPPED_PRODUCT, GATE_ACTOR, detail);
            }
            return new OrderHandoffOutcome(
                    orderId,
                    OrderState.ON_HOLD,
                    OrderHoldReason.UNMAPPED_PRODUCT,
                    SagaHoldReason.UNMAPPED_PRODUCT,
                    true,
                    sortedUnmapped,
                    List.of(),
                    0
            );
        }

        List<DownstreamHandoffEffect> emittedEffects = new ArrayList<>(resolvedLines.size());
        int newEffectsCreatedCount = 0;

        for (ResolvedHandoffLine resolved : resolvedLines) {
            DownstreamHandoffEffect effect = repository.recordEffectIfAbsent(
                    cleanTenant,
                    orderId,
                    resolved.skuCode(),
                    resolved.mapping().targetSystem(),
                    resolved.businessKey(),
                    resolved.payloadDigest(),
                    now
            );
            emittedEffects.add(effect);
            if (!effect.deduplicatedReplay()) {
                newEffectsCreatedCount++;
            }
        }

        return new OrderHandoffOutcome(
                orderId,
                OrderState.IN_FULFILLMENT,
                null,
                null,
                false,
                List.of(),
                emittedEffects,
                newEffectsCreatedCount
        );
    }

    private void placeOrderOnHoldIfPresent(String tenantId, UUID orderId, Instant now) {
        if (orderRepository == null) {
            return;
        }
        Optional<Order> existingOpt = orderRepository.findById(orderId)
                .filter(order -> tenantId.equals(order.tenantId()));
        if (existingOpt.isEmpty()) {
            return;
        }
        Order existing = existingOpt.get();
        if (existing.state() == OrderState.ON_HOLD && existing.holdReason() == OrderHoldReason.UNMAPPED_PRODUCT) {
            return;
        }
        OrderState preHoldState = switch (existing.state()) {
            case SUBMITTED, DECOMPOSED, IN_FULFILLMENT -> existing.state();
            default -> existing.preHoldState();
        };
        Order heldOrder = new Order(
                existing.id(),
                existing.tenantId(),
                existing.sourceType(),
                existing.sourceId(),
                existing.sourceAmendmentNo(),
                existing.customerId(),
                existing.currencyCode(),
                existing.totalAmount(),
                OrderState.ON_HOLD,
                OrderHoldReason.UNMAPPED_PRODUCT,
                preHoldState,
                existing.version(),
                existing.createdAt(),
                now,
                existing.cancelledAt(),
                existing.cancelReason()
        );
        orderRepository.updateWithOptimisticLock(heldOrder, existing.version());
    }

    private static boolean isGatedDeliveryModel(DeliveryModel deliveryModel) {
        return deliveryModel == DeliveryModel.SAAS
                || deliveryModel == DeliveryModel.ON_PREM
                || deliveryModel == DeliveryModel.HYBRID;
    }

    private static String requireNonBlank(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return raw.trim();
    }

    private record ResolvedHandoffLine(
            String skuCode,
            String businessKey,
            String payloadDigest,
            FulfillmentSkuMapping mapping) {
    }
}
