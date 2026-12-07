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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-449 / BC-05-03: the QuotePriced v1 contract and its wire shape. */
@DisplayName("DRG-449: QuotePriced v1 contract")
class QuotePricedEventContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    @DisplayName("cpq.quote.priced is PUBLISHED v1 by quote-service with this payload class")
    void registeredAsPublishedByQuoteService() {
        EventContract contract = EventContractRegistry.forTopic("cpq.quote.priced").orElse(null);

        assertThat(contract).as("registry entry for cpq.quote.priced").isNotNull();
        assertThat(contract.eventType()).isEqualTo(QuotePricedEvent.EVENT_TYPE);
        assertThat(contract.eventVersion()).isEqualTo(QuotePricedEvent.EVENT_VERSION);
        assertThat(contract.owner()).isEqualTo("quote-service");
        assertThat(contract.status()).isEqualTo(Status.PUBLISHED);
        assertThat(contract.payloadClass()).isEqualTo(QuotePricedEvent.class);
    }

    @Test
    @DisplayName("absent nullable fields, including a line without margin, are omitted rather than written as null")
    void absentNullableFieldsAreOmitted() throws Exception {
        QuotePricedEvent event = QuotePricedEvent.builder()
                .eventId("e-1").eventType("QuotePriced").eventVersion(1)
                .occurredAt(Instant.parse("2026-12-05T10:00:00Z"))
                .quoteId("1").quoteUuid("u-1").quoteNumber("Q-1").currency("USD")
                .subtotal(new BigDecimal("500.00")).totalDiscount(new BigDecimal("50.00"))
                .totalAmount(new BigDecimal("450.00"))
                .lines(List.of(QuotePricedEvent.PricedLine.builder()
                        .lineItemId("7").productExternalId("PROD-001").quantity(5)
                        .listPrice(new BigDecimal("100.00")).discountAmount(new BigDecimal("50.00"))
                        .netPrice(new BigDecimal("90.0000")).extendedAmount(new BigDecimal("450.00"))
                        .build()))
                .build();

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(event));

        assertThat(json.has("tenantId")).isFalse();
        assertThat(json.has("approvalTier")).isFalse();
        assertThat(json.get("lines").get(0).has("marginFraction")).isFalse();
        assertThat(json.get("lines").get(0).get("extendedAmount").decimalValue()).isEqualByComparingTo("450.00");
    }

    @Test
    @DisplayName("a reader tolerates a later additive field without a version bump")
    void toleratesLaterAdditiveFields() throws Exception {
        ObjectMapper strict = new ObjectMapper().registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        QuotePricedEvent read = strict.readValue(
                "{\"quoteNumber\":\"Q-1\",\"pricingRunId\":\"r-1\",\"lines\":[{\"lineItemId\":\"7\",\"surcharge\":1}]}",
                QuotePricedEvent.class);

        assertThat(read.getQuoteNumber()).isEqualTo("Q-1");
        assertThat(read.getLines()).hasSize(1);
    }
}
