package com.opencrm.product.categorytree;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.product.attribute.ProductAttributeDto;

import java.util.List;

/**
 * DRG-419: GetAttributeSchema.
 *
 * @param productId      set only on a product's schema
 * @param categoryNodeId the node asked for, or the product's node; absent for a product that has none
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AttributeSchemaDto(Long productId, Long categoryNodeId, List<Entry> attributes) {

    /**
     * @param categoryNodeId the node whose assignment puts the attribute in the schema; absent when it is there
     *                       only because the product holds a value for it
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Entry(ProductAttributeDto attribute, Long categoryNodeId) {
    }
}
