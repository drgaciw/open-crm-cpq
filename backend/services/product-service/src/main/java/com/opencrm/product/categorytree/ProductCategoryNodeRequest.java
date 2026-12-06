package com.opencrm.product.categorytree;

import jakarta.validation.constraints.NotNull;

public record ProductCategoryNodeRequest(@NotNull(message = "categoryNodeId is required") Long categoryNodeId) {
}
