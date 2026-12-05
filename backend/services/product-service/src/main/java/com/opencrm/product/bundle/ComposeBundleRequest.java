package com.opencrm.product.bundle;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * ComposeBundle (DRG-420 / BC-01-03): the whole structure of one bundle. It replaces any existing components.
 *
 * @param minItems   fewest distinct components the bundle may declare; null for no bound
 * @param maxItems   most distinct components the bundle may declare; null for no bound
 * @param components the components; an empty list clears the structure
 */
public record ComposeBundleRequest(
        @PositiveOrZero Integer minItems,
        @PositiveOrZero Integer maxItems,
        @NotNull @Size(max = 100) List<@NotNull @Valid Component> components) {

    /**
     * @param sku              component SKU as published in {@code catalogVersionId}
     * @param catalogVersionId published catalog version id (PublishCatalog)
     * @param required         false for an optional component
     * @param minQuantity      fewest units; at least 1 for a required component
     * @param maxQuantity      most units
     * @param quantity         default units; when null, {@code max(minQuantity, 1)}
     * @param sortOrder        display order; when null, the position in the list
     */
    public record Component(
            @NotBlank @Size(max = 100) String sku,
            @NotBlank @Size(max = 36) String catalogVersionId,
            @NotNull Boolean required,
            @NotNull @PositiveOrZero Integer minQuantity,
            @NotNull @Positive Integer maxQuantity,
            @Positive Integer quantity,
            @PositiveOrZero Integer sortOrder) {
    }
}
