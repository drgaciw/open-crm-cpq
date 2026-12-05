package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Event published when ComposeBundle (re)defines a bundle's component structure (DRG-420 / BC-01-03).
 * Topic: cpq.product.bundle.composed
 * Publisher: product-service
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class BundleComposedEvent {
    /** Bundle uuid. */
    private String bundleId;
    /** Parent product that represents the bundle. */
    private String productId;
    private String tenantId;
    private Integer minItems;
    private Integer maxItems;
    private List<Component> components;
    private Instant composedAt;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Component {
        private String sku;
        private String catalogVersionId;
        private boolean required;
        private int quantity;
        private int minQuantity;
        private int maxQuantity;
    }
}
