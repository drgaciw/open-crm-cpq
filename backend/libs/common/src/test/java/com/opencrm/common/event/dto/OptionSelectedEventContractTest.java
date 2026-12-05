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
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-946 (DoD P06) for DRG-425 / BC-02-02: the OptionSelected v1 contract and its wire shape. Characterization
 * test: the payload class and registry entry landed with #1192, so it pins what is already on {@code main}.
 */
@DisplayName("DRG-425: OptionSelected v1 contract")
class OptionSelectedEventContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static final Instant AT = Instant.parse("2026-12-05T10:00:00Z");

    @Test
    @DisplayName("cpq.configuration.option.selected is PUBLISHED v1 by configuration-engine with this payload class")
    void registeredAsPublishedByConfigurationEngine() {
        EventContract contract = EventContractRegistry.forTopic("cpq.configuration.option.selected").orElse(null);

        assertThat(contract).as("registry entry for cpq.configuration.option.selected").isNotNull();
        assertThat(contract).isSameAs(EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1);
        assertThat(contract.eventType()).isEqualTo("OptionSelected").isEqualTo(OptionSelectedEvent.EVENT_TYPE);
        assertThat(contract.eventVersion()).isEqualTo(1).isEqualTo(OptionSelectedEvent.EVENT_VERSION);
        assertThat(contract.owner()).isEqualTo("configuration-engine");
        assertThat(contract.status()).isEqualTo(Status.PUBLISHED);
        assertThat(contract.payloadClass()).isEqualTo(OptionSelectedEvent.class);
        assertThat(EventContractRegistry.all().stream().filter(c -> c.topic().equals(contract.topic())))
                .as("one contract per topic").hasSize(1);
    }

    @Test
    @DisplayName("the v1 payload carries exactly the agreed fields, with eventType and eventVersion defaulted")
    void v1PayloadShape() throws Exception {
        OptionSelectedEvent event = OptionSelectedEvent.v1("42", "10", null, "cat-1", "rules-1", "tenant-a",
                "user-425", OptionSelectedEvent.ACTION_SELECTED, "addon", "30", null, true, AT,
                OptionSelectedEvent.CorrelationSnapshot.builder()
                        .correlationId("c-1").causationId("select-option").sourceService("configuration-engine")
                        .build());

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(event));

        Set<String> fields = new TreeSet<>();
        json.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrderElementsOf(List.of(
                "eventType", "eventVersion", "sessionId", "productId", "bundleId", "catalogVersion",
                "ruleSetVersion", "tenantId", "userId", "action", "optionKey", "optionValue",
                "previousOptionValue", "valid", "occurredAt", "correlation"));
        assertThat(json.get("eventType").asText()).isEqualTo("OptionSelected");
        assertThat(json.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(json.get("action").asText()).isEqualTo("SELECTED");
        assertThat(json.get("valid").isBoolean()).isTrue();
        assertThat(json.get("occurredAt").asText()).isEqualTo("2026-12-05T10:00:00Z");
        assertThat(json.get("correlation").get("causationId").asText()).isEqualTo("select-option");
    }

    @Test
    @DisplayName("a deselect writes a null optionValue and keeps the previous value")
    void deselectCarriesPreviousValue() throws Exception {
        OptionSelectedEvent event = OptionSelectedEvent.v1("42", null, "B-1", "cat-1", "rules-1", null, "user-425",
                OptionSelectedEvent.ACTION_DESELECTED, "addon", null, "30", true, AT, null);

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(event));

        assertThat(json.get("action").asText()).isEqualTo("DESELECTED");
        assertThat(json.get("optionValue").isNull()).isTrue();
        assertThat(json.get("previousOptionValue").asText()).isEqualTo("30");
        assertThat(json.get("bundleId").asText()).isEqualTo("B-1");
        assertThat(json.get("productId").isNull()).isTrue();
    }

    @Test
    @DisplayName("the payload round-trips through the registered payload class unchanged")
    void roundTripsThroughThePayloadClass() throws Exception {
        OptionSelectedEvent event = OptionSelectedEvent.v1("42", "10", null, "cat-1", "rules-1", "tenant-a",
                "user-425", OptionSelectedEvent.ACTION_SELECTED, "addon", "30", "20", false, AT,
                OptionSelectedEvent.CorrelationSnapshot.builder().correlationId("c-1").build());

        Object read = MAPPER.readValue(MAPPER.writeValueAsString(event),
                EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1.payloadClass());

        assertThat(read).isEqualTo(event);
    }

    @Test
    @DisplayName("a reader tolerates a later additive field without a version bump")
    void toleratesLaterAdditiveFields() throws Exception {
        ObjectMapper strict = new ObjectMapper().registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        OptionSelectedEvent read = strict.readValue(
                "{\"optionKey\":\"addon\",\"optionValue\":\"30\",\"selectionSource\":\"GUIDED\","
                        + "\"correlation\":{\"correlationId\":\"c-1\",\"traceparent\":\"00-x\"}}",
                OptionSelectedEvent.class);

        assertThat(read.getOptionKey()).isEqualTo("addon");
        assertThat(read.getOptionValue()).isEqualTo("30");
        assertThat(read.getCorrelation().getCorrelationId()).isEqualTo("c-1");
        assertThat(read.getEventType()).as("absent on the wire, defaulted by the v1 class").isEqualTo("OptionSelected");
    }
}
