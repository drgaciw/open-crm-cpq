package com.opencrm.crm.fields;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Sort over one standard or custom field key. */
public record SavedViewSort(
        @NotBlank(message = "Sort key is required")
        @Size(max = 64, message = "Sort key must not exceed 64 characters")
        String key,
        @NotNull(message = "Sort direction is required")
        Direction direction) {

    public enum Direction {
        ASC,
        DESC
    }
}
