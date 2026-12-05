package com.opencrm.product.classification;

import java.time.Instant;

/** DRG-493 / BC-15-01 GetClassification response. Never the JPA entity (ADR-006). */
public record ProductClassificationDto(
        Long productId,
        String eccn,
        String hsCode,
        String countryOfOrigin,
        Instant classifiedAt) {

    static ProductClassificationDto of(ProductClassification record) {
        return new ProductClassificationDto(record.getProductId(), record.getEccn(), record.getHsCode(),
                record.getCountryOfOrigin(), record.getClassifiedAt());
    }
}
