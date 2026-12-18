package com.opencrm.product.familyoffer;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * Raised when creating a second sellable variant with an identical combination of variant axes inside
 * the same product family, carrying the conflicting existing variant ID and SKU (DRG-1065 N3.2).
 */
public class DuplicateVariantAxesException extends BusinessException {

    public static final String ERROR_CODE = "DUPLICATE_VARIANT_AXES";

    private final Long conflictingVariantId;
    private final String conflictingSku;

    public DuplicateVariantAxesException(Long conflictingVariantId, String conflictingSku) {
        super("Duplicate variant axes inside family; conflicts with existing variant id="
                + conflictingVariantId + " sku=" + conflictingSku,
                HttpStatus.CONFLICT, ERROR_CODE);
        this.conflictingVariantId = conflictingVariantId;
        this.conflictingSku = conflictingSku;
    }

    public Long getConflictingVariantId() {
        return conflictingVariantId;
    }

    public String getConflictingSku() {
        return conflictingSku;
    }
}
