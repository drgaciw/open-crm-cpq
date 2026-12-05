package com.opencrm.crm.consent;

import java.time.Instant;

/** One consent decision as the API returns it. */
public record ConsentResponse(
        String id,
        String purpose,
        ConsentStatus status,
        String source,
        Instant occurredAt,
        String recordedBy) {

    static ConsentResponse of(ContactConsent consent) {
        return new ConsentResponse(consent.getUuid(), consent.getPurpose(), consent.getStatus(), consent.getSource(),
                consent.getOccurredAt(), consent.getPrincipal());
    }
}
