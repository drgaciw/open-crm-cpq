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

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-450 / BC-05-04: the QuoteRevised v1 contract and its wire shape. */
@DisplayName("DRG-450: QuoteRevised v1 contract")
class QuoteRevisedEventContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    @DisplayName("cpq.quote.revised is PUBLISHED v1 by quote-service with this payload class")
    void registeredAsPublishedByQuoteService() {
        EventContract contract = EventContractRegistry.forTopic("cpq.quote.revised").orElse(null);

        assertThat(contract).as("registry entry for cpq.quote.revised").isNotNull();
        assertThat(contract.eventType()).isEqualTo(QuoteRevisedEvent.EVENT_TYPE);
        assertThat(contract.eventVersion()).isEqualTo(QuoteRevisedEvent.EVENT_VERSION);
        assertThat(contract.owner()).isEqualTo("quote-service");
        assertThat(contract.status()).isEqualTo(Status.PUBLISHED);
        assertThat(contract.payloadClass()).isEqualTo(QuoteRevisedEvent.class);
    }

    @Test
    @DisplayName("the payload carries both version numbers and omits an absent tenant")
    void carriesVersionNumbers() throws Exception {
        QuoteRevisedEvent event = QuoteRevisedEvent.builder()
                .eventId("e-1").eventType("QuoteRevised").eventVersion(1)
                .occurredAt(Instant.parse("2026-12-05T10:00:00Z"))
                .quoteId("1").quoteUuid("u-1").quoteNumber("Q-1")
                .revisedVersionNumber(2).currentVersionNumber(3).previousStatus("SENT")
                .build();

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(event));

        assertThat(json.get("revisedVersionNumber").asInt()).isEqualTo(2);
        assertThat(json.get("currentVersionNumber").asInt()).isEqualTo(3);
        assertThat(json.has("tenantId")).isFalse();
    }

    @Test
    @DisplayName("a reader tolerates a later additive field without a version bump")
    void toleratesLaterAdditiveFields() throws Exception {
        ObjectMapper strict = new ObjectMapper().registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        QuoteRevisedEvent read = strict.readValue(
                "{\"quoteNumber\":\"Q-1\",\"revisedVersionNumber\":1,\"reasonCode\":\"x\"}", QuoteRevisedEvent.class);

        assertThat(read.getRevisedVersionNumber()).isEqualTo(1);
    }
}
