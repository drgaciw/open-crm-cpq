package com.opencrm.pricing.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.ProductDefinedEvent;
import com.opencrm.common.event.dto.ProductRevisedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * DRG-530 (BC-03-14, margin review M5): replicates the catalog's unit of measure into pricing's catalog replica
 * ({@code pricing_products.unit_of_measure}) from product-service's ProductDefined v1 and ProductRevised v1, so the F-2
 * cost import can check a row's billing unit against the catalog.
 *
 * <p>Scope is the unit only. The row is matched by {@code external_id = productId} and is never created here: neither
 * event carries {@code product_type}, which the replica requires, so a product the replica does not hold is skipped
 * (logged at INFO) and its rows stay {@code UNKNOWN_PRODUCT} on import, as before.
 *
 * <p>Idempotent and ordered by event time (ADR-018 D6): {@link PricingProductRepository#replicateUnitOfMeasure} applies
 * an event only when it is newer than the one the replica holds, so a re-delivery is a no-op and an older event
 * delivered late does not roll the unit back. {@code CatalogUnitReplicationReplayIntegrationTest} proves both on
 * PostgreSQL. A payload that cannot be read, or lacks {@code productId} or its timestamp, is a
 * {@link NonRetryableEventException} and goes to {@code <topic>.DLT} at once; other failures are retried and then sent
 * there by the shared error handler (D7).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CatalogUnitReplicationConsumer {

    static final String GROUP_ID = "pricing-service-catalog-unit";

    private final PricingProductRepository products;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopics.PRODUCT_DEFINED, groupId = GROUP_ID,
            properties = "auto.offset.reset=earliest")
    public void handleProductDefined(String message) {
        ProductDefinedEvent event = read(message, ProductDefinedEvent.class);
        replicate(event.getProductId(), event.getUnitOfMeasure(), event.getDefinedAt(), "ProductDefined");
    }

    @KafkaListener(topics = KafkaTopics.PRODUCT_REVISED, groupId = GROUP_ID,
            properties = "auto.offset.reset=earliest")
    public void handleProductRevised(String message) {
        ProductRevisedEvent event = read(message, ProductRevisedEvent.class);
        replicate(event.getProductId(), event.getUnitOfMeasure(), event.getRevisedAt(), "ProductRevised");
    }

    private void replicate(String productId, String unitOfMeasure, Instant asOf, String eventType) {
        if (productId == null || productId.isBlank() || asOf == null) {
            throw new NonRetryableEventException(eventType + " v1 without productId or its timestamp");
        }
        String unit = unitOfMeasure == null || unitOfMeasure.isBlank() ? null : unitOfMeasure.trim();
        int updated = products.replicateUnitOfMeasure(productId, unit, asOf);
        if (updated == 0) {
            log.info("{} for product {}: replica does not hold it or already has a newer unit; nothing applied",
                    eventType, productId);
        } else {
            log.info("{} for product {}: replicated unit of measure '{}' as of {}", eventType, productId, unit, asOf);
        }
    }

    private <T> T read(String message, Class<T> type) {
        try {
            return objectMapper.readValue(message, type);
        } catch (Exception e) {
            throw new NonRetryableEventException("Unreadable " + type.getSimpleName() + " payload", e);
        }
    }
}
