package com.opencrm.crm.retention;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** ReleaseLegalHold body. The reason is kept on the hold row. */
public record LegalHoldReleaseRequest(@NotBlank @Size(max = 500) String reason) {
}
