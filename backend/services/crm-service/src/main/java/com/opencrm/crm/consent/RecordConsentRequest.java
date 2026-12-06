package com.opencrm.crm.consent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * RecordConsent body. Purpose and source are lower-case keys (surrounding spaces and upper case are normalised);
 * the purpose vocabulary is not a closed list yet. The timestamp is the server's, not the client's.
 */
public record RecordConsentRequest(
        @NotBlank
        @Pattern(regexp = ConsentKeys.PURPOSE_INPUT, message = "purpose must be a key such as marketing_email")
        String purpose,
        @NotBlank
        @Pattern(regexp = ConsentKeys.SOURCE_INPUT, message = "source must be a key such as web_form")
        String source) {
}
