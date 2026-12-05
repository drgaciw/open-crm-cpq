package com.opencrm.crm.fields;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Create a saved view. The owner is the current actor; the body cannot supply it. */
public record SavedViewCreateRequest(
        @NotNull(message = "Entity is required")
        FieldEntityKind entity,
        @NotBlank(message = "Name is required")
        @Size(max = 120, message = "Name must not exceed 120 characters")
        String name,
        @NotNull(message = "Visibility is required")
        SavedViewVisibility visibility,
        @Size(max = SavedViewService.MAX_CONDITIONS, message = "Too many filter conditions")
        List<@Valid @NotNull SavedViewCondition> filter,
        @Valid
        SavedViewSort sort,
        @NotEmpty(message = "At least one column is required")
        @Size(max = SavedViewService.MAX_COLUMNS, message = "Too many columns")
        List<@NotBlank String> columns) {
}
