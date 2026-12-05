package com.opencrm.crm.fields;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** One filter condition over a standard or custom field key. */
public record SavedViewCondition(
        @NotBlank(message = "Filter key is required")
        @Size(max = 64, message = "Filter key must not exceed 64 characters")
        String key,
        @NotNull(message = "Filter operator is required")
        SavedViewOperator op,
        @Size(max = 1000, message = "Filter value must not exceed 1000 characters")
        String value) {
}
