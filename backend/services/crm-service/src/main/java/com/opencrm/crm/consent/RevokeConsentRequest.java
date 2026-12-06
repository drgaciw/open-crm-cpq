package com.opencrm.crm.consent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** RevokeConsent body: how the revocation was captured, for example {@code unsubscribe_link}. */
public record RevokeConsentRequest(
        @NotBlank
        @Pattern(regexp = ConsentKeys.SOURCE_INPUT, message = "source must be a key such as unsubscribe_link")
        String source) {
}
