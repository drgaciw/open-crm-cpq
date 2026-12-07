package com.opencrm.common.event.dto;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventContractRegistry.Status;
import com.opencrm.common.event.KafkaTopics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-462 / BC-07-05: RenewalOpportunityCreated v1 wire contract, registry alignment, and tolerance tests. */
@DisplayName("DRG-462: RenewalOpportunityCreated v1 contract")
class RenewalOpportunityCreatedEventContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    @DisplayName("cpq.contract.renewal-opportunity.created is REGISTERED as PUBLISHED v1 by contract-asset-management")
    void registeredAsPublishedByContractAssetManagement() {
        assertThat(KafkaTopics.RENEWAL_OPPORTUNITY_CREATED)
                .isEqualTo("cpq.contract.renewal-opportunity.created");

        EventContract contract = EventContractRegistry.forTopic(KafkaTopics.RENEWAL_OPPORTUNITY_CREATED).orElse(null);

        assertThat(contract).as("registry entry for cpq.contract.renewal-opportunity.created").isNotNull();
        assertThat(contract).isEqualTo(EventContractRegistry.RENEWAL_OPPORTUNITY_CREATED_V1);
        assertThat(contract.eventType()).isEqualTo("RenewalOpportunityCreated");
        assertThat(contract.eventVersion()).isEqualTo(1);
        assertThat(contract.owner()).isEqualTo("contract-asset-management");
        assertThat(contract.topic()).isEqualTo(KafkaTopics.RENEWAL_OPPORTUNITY_CREATED);
        assertThat(contract.status()).isEqualTo(Status.PUBLISHED);
        assertThat(contract.payloadClass()).isEqualTo(RenewalOpportunityCreatedEvent.class);
    }

    @Test
    @DisplayName("JSON round-trip preserves all 23 fields including dates, instant, and exact BigDecimal scale")
    void roundTripPreservesAllFieldsAndExactBigDecimalScale() throws Exception {
        RenewalOpportunityCreatedEvent event = new RenewalOpportunityCreatedEvent(
                "11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222",
                "CTR-2026-0042",
                "33333333-3333-4333-8333-333333333333",
                "44444444-4444-4444-8444-444444444444",
                "EXT-CUST-42",
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 12, 31),
                12,
                "USD",
                new BigDecimal("120000.00"),
                new BigDecimal("126000.00"),
                "UPLIFT_PCT",
                new BigDecimal("5.0000"),
                "CONTRACTED_NET",
                "AGREEMENT",
                false,
                false,
                "55555555-5555-4555-8555-555555555555",
                3,
                "user:renewal-admin",
                Instant.parse("2026-12-07T14:00:00Z")
        );

        String json = MAPPER.writeValueAsString(event);
        RenewalOpportunityCreatedEvent read = MAPPER.readValue(json, RenewalOpportunityCreatedEvent.class);

        assertThat(read).isEqualTo(event);
        assertThat(read.priorArr()).isEqualTo(new BigDecimal("120000.00"));
        assertThat(read.priorArr().scale()).isEqualTo(2);
        assertThat(read.upliftedArr()).isEqualTo(new BigDecimal("126000.00"));
        assertThat(read.upliftedArr().scale()).isEqualTo(2);
        assertThat(read.upliftPercentPoints()).isEqualTo(new BigDecimal("5.0000"));
        assertThat(read.upliftPercentPoints().scale()).isEqualTo(4);

        JsonNode tree = MAPPER.readTree(json);
        assertThat(tree.get("currentEndDate").asText()).isEqualTo("2026-12-31");
        assertThat(tree.get("renewalStartDate").asText()).isEqualTo("2027-01-01");
        assertThat(tree.get("renewalEndDate").asText()).isEqualTo("2027-12-31");
        assertThat(tree.get("createdAt").asText()).isEqualTo("2026-12-07T14:00:00Z");
    }

    @Test
    @DisplayName("absent nullable fields are omitted from serialized JSON (NON_NULL)")
    void absentNullableFieldsAreOmitted() throws Exception {
        RenewalOpportunityCreatedEvent event = new RenewalOpportunityCreatedEvent(
                "11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222",
                "CTR-2026-0099",
                "33333333-3333-4333-8333-333333333333",
                "44444444-4444-4444-8444-444444444444",
                null,
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 12, 31),
                12,
                "USD",
                new BigDecimal("50000.00"),
                new BigDecimal("50000.00"),
                "SAME",
                null,
                "CONTRACTED_NET",
                "DEFAULT",
                false,
                false,
                null,
                null,
                "user:renewal-admin",
                Instant.parse("2026-12-07T14:05:00Z")
        );

        JsonNode tree = MAPPER.readTree(MAPPER.writeValueAsString(event));

        assertThat(tree.has("customerExternalId")).isFalse();
        assertThat(tree.has("upliftPercentPoints")).isFalse();
        assertThat(tree.has("renewalPolicyId")).isFalse();
        assertThat(tree.has("renewalPolicyVersion")).isFalse();
        assertThat(tree.get("upliftMode").asText()).isEqualTo("SAME");
        assertThat(tree.get("upliftPrecedenceLevel").asText()).isEqualTo("DEFAULT");
    }

    @Test
    @DisplayName("reader tolerates later additive unknown fields even with strict FAIL_ON_UNKNOWN_PROPERTIES")
    void toleratesUnknownAdditiveFields() throws Exception {
        ObjectMapper strict = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        String payloadWithFutureField = """
                {
                  "renewalOpportunityId": "11111111-1111-4111-8111-111111111111",
                  "contractId": "22222222-2222-4222-8222-222222222222",
                  "contractNumber": "CTR-2026-0042",
                  "tenantId": "33333333-3333-4333-8333-333333333333",
                  "customerAccountId": "44444444-4444-4444-8444-444444444444",
                  "currentEndDate": "2026-12-31",
                  "renewalStartDate": "2027-01-01",
                  "renewalEndDate": "2027-12-31",
                  "renewalTermMonths": 12,
                  "currencyCode": "USD",
                  "priorArr": 81000.00,
                  "upliftedArr": 85050.00,
                  "upliftMode": "UPLIFT_PCT",
                  "upliftPercentPoints": 5.0000,
                  "upliftBasis": "CONTRACTED_NET",
                  "upliftPrecedenceLevel": "LINE",
                  "capApplied": true,
                  "floorApplied": false,
                  "createdBy": "user:ops",
                  "createdAt": "2026-12-07T14:10:00Z",
                  "futureAdditiveField": "v1-compatible",
                  "nestedFuture": {"flag": true}
                }
                """;

        RenewalOpportunityCreatedEvent read = strict.readValue(
                payloadWithFutureField, RenewalOpportunityCreatedEvent.class);

        assertThat(read.contractNumber()).isEqualTo("CTR-2026-0042");
        assertThat(read.priorArr()).isEqualTo(new BigDecimal("81000.00"));
        assertThat(read.upliftedArr()).isEqualTo(new BigDecimal("85050.00"));
        assertThat(read.upliftPercentPoints()).isEqualTo(new BigDecimal("5.0000"));
        assertThat(read.capApplied()).isTrue();
        assertThat(read.floorApplied()).isFalse();
        assertThat(read.renewalPolicyId()).isNull();
    }
}
