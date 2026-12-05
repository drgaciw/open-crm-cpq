package com.opencrm.pricing.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.NonRetryableEventException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@Tag("unit")
@DisplayName("DRG-530: CatalogUnitReplicationConsumer copies the catalog unit of measure into pricing_products")
class CatalogUnitReplicationConsumerTest {

    private PricingProductRepository products;
    private CatalogUnitReplicationConsumer consumer;

    @BeforeEach
    void wire() {
        products = mock(PricingProductRepository.class);
        consumer = new CatalogUnitReplicationConsumer(products, new ObjectMapper().findAndRegisterModules());
    }

    @Test
    @DisplayName("ProductDefined v1 sets the unit as of definedAt, matched by productId")
    void defined() {
        consumer.handleProductDefined("""
                {"eventId":"e1","eventType":"ProductDefined","eventVersion":1,"productId":"42","sku":"SKU-42",
                 "name":"Seat","unitOfMeasure":"seat","lifecycleState":"DRAFT","definedAt":"2026-12-01T10:00:00Z"}""");

        verify(products).replicateUnitOfMeasure("42", "seat", Instant.parse("2026-12-01T10:00:00Z"));
    }

    @Test
    @DisplayName("ProductRevised v1 sets the unit as of revisedAt; a blank unit replicates as none")
    void revised() {
        consumer.handleProductRevised("""
                {"productId":"42","sku":"SKU-42","unitOfMeasure":"  ","revisedAt":"2026-12-02T10:00:00Z"}""");

        verify(products).replicateUnitOfMeasure("42", null, Instant.parse("2026-12-02T10:00:00Z"));
    }

    @Test
    @DisplayName("an unparseable payload, or one without productId or timestamp, goes to the DLT at once")
    void poison() {
        assertThatThrownBy(() -> consumer.handleProductDefined("{not json"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> consumer.handleProductRevised(
                "{\"unitOfMeasure\":\"seat\",\"revisedAt\":\"2026-12-02T10:00:00Z\"}"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> consumer.handleProductRevised("{\"productId\":\"42\",\"unitOfMeasure\":\"seat\"}"))
                .isInstanceOf(NonRetryableEventException.class);
        verify(products, never()).replicateUnitOfMeasure(any(), any(), any());
    }
}
