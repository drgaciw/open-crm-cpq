package com.opencrm.product.modelversion;

import jakarta.validation.constraints.NotBlank;

public record ActivateVersionRequest(@NotBlank String environment) {
}
