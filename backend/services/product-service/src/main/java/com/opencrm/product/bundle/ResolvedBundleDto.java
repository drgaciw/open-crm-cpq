package com.opencrm.product.bundle;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * ResolveBundle result (DRG-420 / BC-01-03): a bundle expanded to its component tree.
 *
 * @param level 1 for the requested bundle, 2 and 3 for nested ones
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResolvedBundleDto(
        Long bundleId,
        Long productId,
        String sku,
        String name,
        int level,
        Integer minItems,
        Integer maxItems,
        List<Component> components) {

    /**
     * @param name   product name as frozen in the referenced catalog version
     * @param bundle the nested structure when the component product is itself a bundle, otherwise absent
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Component(
            Long productId,
            String sku,
            String name,
            String catalogVersionId,
            Integer catalogVersionNumber,
            boolean required,
            int quantity,
            int minQuantity,
            int maxQuantity,
            int sortOrder,
            ResolvedBundleDto bundle) {
    }
}
