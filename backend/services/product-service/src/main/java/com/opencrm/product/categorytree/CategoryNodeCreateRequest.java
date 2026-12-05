package com.opencrm.product.categorytree;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param parentId null adds a root node */
public record CategoryNodeCreateRequest(
        @NotBlank(message = "Name is required")
        @Size(max = 100, message = "Name must not exceed 100 characters")
        String name,
        Long parentId) {
}
