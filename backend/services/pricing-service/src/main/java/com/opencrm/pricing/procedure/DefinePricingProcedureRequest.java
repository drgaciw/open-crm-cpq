package com.opencrm.pricing.procedure;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record DefinePricingProcedureRequest(
        @NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9._-]+") String procedureKey,
        @NotBlank @Size(max = 255) String name,
        @NotEmpty List<@NotNull ProcedureStageType> stages) {
}
