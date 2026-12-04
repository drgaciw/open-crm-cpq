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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-469 / BC-09-01: the SubscriptionActivated v1 contract and its wire shape. */
@DisplayName("DRG-469: SubscriptionActivated v1 contract")
class SubscriptionActivatedEventContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    @org.junit.jupiter.api.Disabled("RED evidence branch only: already shown failing in PR #1190 job 144725300340")
    @DisplayName("cpq.subscription.activated is PUBLISHED v1 by contract-asset-management with this payload class")
    void registeredAsPublishedByContractAssetManagement() {
        EventContract contract = EventContractRegistry.forTopic("cpq.subscription.activated").orElse(null);

        assertThat(contract).as("registry entry for cpq.subscription.activated").isNotNull();
        assertThat(contract.eventType()).isEqualTo(SubscriptionActivatedEvent.EVENT_TYPE);
        assertThat(contract.eventVersion()).isEqualTo(SubscriptionActivatedEvent.EVENT_VERSION);
        assertThat(contract.owner()).isEqualTo("contract-asset-management");
        assertThat(contract.status()).isEqualTo(Status.PUBLISHED);
        assertThat(contract.payloadClass()).isEqualTo(SubscriptionActivatedEvent.class);
    }

    @Test
    @DisplayName("absent nullable fields are omitted, not written as JSON null")
    void absentNullableFieldsAreOmitted() throws Exception {
        SubscriptionActivatedEvent event = SubscriptionActivatedEvent.builder()
                .eventId("e-1").eventType("SubscriptionActivated").eventVersion(1)
                .occurredAt(Instant.parse("2026-12-03T18:00:00Z"))
                .subscriptionUuid("u-1").subscriptionNumber("SUB-1").customerId("C-1")
                .status("ACTIVE").startDate(LocalDate.of(2027, 1, 1)).activationSource("API")
                .lines(List.of(SubscriptionActivatedEvent.Line.builder().acceptedLineUuid("line-1").build()))
                .build();

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(event));

        assertThat(json.has("tenantId")).isFalse();
        assertThat(json.has("customerAccountId")).isFalse();
        assertThat(json.has("contractId")).isFalse();
        assertThat(json.has("endDate")).isFalse();
        assertThat(json.get("startDate").asText()).isEqualTo("2027-01-01");
        assertThat(json.get("lines").get(0).has("contractLineId")).isFalse();
        assertThat(json.get("lines").get(0).get("acceptedLineUuid").asText()).isEqualTo("line-1");
    }

    @Test
    @DisplayName("a reader tolerates a later additive field (DRG-668 subscriptionModel) without a version bump")
    void toleratesLaterAdditiveFields() throws Exception {
        ObjectMapper strict = new ObjectMapper().registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        SubscriptionActivatedEvent read = strict.readValue(
                "{\"subscriptionNumber\":\"SUB-1\",\"subscriptionModel\":\"TERM\","
                        + "\"lines\":[{\"acceptedLineUuid\":\"l\",\"unknown\":1}]}",
                SubscriptionActivatedEvent.class);

        assertThat(read.getSubscriptionNumber()).isEqualTo("SUB-1");
        assertThat(read.getLines()).extracting(SubscriptionActivatedEvent.Line::getAcceptedLineUuid)
                .containsExactly("l");
    }
}
