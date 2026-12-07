package com.opencrm.product.modelversion;

import jakarta.validation.constraints.NotBlank;

public record TagVersionRequest(@NotBlank String tag) {
}
