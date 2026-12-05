package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Event published when a product's export classification is set or replaced (DRG-493 / BC-15-01:
 * ClassifyProduct). It carries the whole current ClassificationRecord, so a consumer never needs the previous one.
 * Topic: cpq.product.classified
 * Publisher: Product Catalog
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ProductClassifiedEvent {
    private String productId;
    private String sku;
    /** Export Control Classification Number, for example {@code 5D002} or {@code EAR99}. */
    private String eccn;
    /** Harmonized System code, 6 to 10 digits without separators. */
    private String hsCode;
    /** ISO 3166-1 alpha-2 country of origin. */
    private String countryOfOrigin;
    private Instant classifiedAt;
}
