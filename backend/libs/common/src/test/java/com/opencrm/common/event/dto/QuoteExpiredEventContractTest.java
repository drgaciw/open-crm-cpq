package com.opencrm.common.event.dto;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventContractRegistry.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-451 / BC-05-05: the QuoteExpired v1 contract and its wire shape. */
@DisplayName("DRG-451: QuoteExpired v1 contract")
class QuoteExpiredEventContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    @DisplayName("cpq.quote.expired is PUBLISHED v1 by quote-service with this payload class")
    void registeredAsPublishedByQuoteService() {
        EventContract contract = EventContractRegistry.forTopic("cpq.quote.expired").orElse(null);

        assertThat(contract).as("registry entry for cpq.quote.expired").isNotNull();
        assertThat(contract.eventType()).isEqualTo(QuoteExpiredEvent.EVENT_TYPE);
        assertThat(contract.eventVersion()).isEqualTo(QuoteExpiredEvent.EVENT_VERSION);
        assertThat(contract.owner()).isEqualTo("quote-service");
        assertThat(contract.status()).isEqualTo(Status.PUBLISHED);
        assertThat(contract.payloadClass()).isEqualTo(QuoteExpiredEvent.class);
    }

    @Test
    @DisplayName("absent nullable fields are omitted, not written as JSON null")
    void absentNullableFieldsAreOmitted() throws Exception {
        QuoteExpiredEvent event = QuoteExpiredEvent.builder()
                .eventId("e-1").eventType("QuoteExpired").eventVersion(1)
                .occurredAt(Instant.parse("2026-12-05T10:00:00Z"))
                .quoteId("1").quoteUuid("u-1").quoteNumber("Q-1").accountId("CUST-1")
                .previousStatus("SENT").validUntil(LocalDate.of(2026, 12, 4))
                .trigger(QuoteExpiredEvent.TRIGGER_SCHEDULED)
                .build();

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(event));

        assertThat(json.has("tenantId")).isFalse();
        assertThat(json.has("dealExternalId")).isFalse();
        assertThat(json.get("validUntil").asText()).isEqualTo("2026-12-04");
        assertThat(json.get("trigger").asText()).isEqualTo("SCHEDULED");
    }

    @Test
    @DisplayName("a reader tolerates a later additive field without a version bump")
    void toleratesLaterAdditiveFields() throws Exception {
        ObjectMapper strict = new ObjectMapper().registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        QuoteExpiredEvent read = strict.readValue(
                "{\"quoteNumber\":\"Q-1\",\"expiryReason\":\"VALIDITY_ELAPSED\"}", QuoteExpiredEvent.class);

        assertThat(read.getQuoteNumber()).isEqualTo("Q-1");
    }
}
