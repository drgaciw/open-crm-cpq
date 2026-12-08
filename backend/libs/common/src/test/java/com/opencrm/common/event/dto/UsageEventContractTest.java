package com.opencrm.common.event.dto;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventContractRegistry.Kind;
import com.opencrm.common.event.EventContractRegistry.Status;
import com.opencrm.common.event.KafkaTopics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-470 / DRG-471: PUBLISHED v1 wire contracts, registry alignment, BigDecimal precision, NON_NULL omission,
 * and unknown-property tolerance for {@link UsageIngestedEvent} and {@link UsageRatedEvent}.
 */
@DisplayName("DRG-470 / DRG-471: UsageIngested & UsageRated PUBLISHED v1 contracts")
class UsageEventContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static final ObjectMapper STRICT_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    @Test
    @DisplayName("USAGE_INGESTED_V1 and USAGE_RATED_V1 are registered in ALL as PUBLISHED EVENT contracts owned by contract-asset-management")
    void registeredAsPublishedEventsOwnedByContractAssetManagement() {
        assertThat(KafkaTopics.USAGE_INGESTED).isEqualTo("cpq.contract.usage.ingested");
        assertThat(KafkaTopics.USAGE_RATED).isEqualTo("cpq.contract.usage.rated");

        assertThat(EventContractRegistry.all())
                .contains(EventContractRegistry.USAGE_INGESTED_V1, EventContractRegistry.USAGE_RATED_V1);

        EventContract ingested = EventContractRegistry.forTopic(KafkaTopics.USAGE_INGESTED).orElse(null);
        assertThat(ingested).isEqualTo(EventContractRegistry.USAGE_INGESTED_V1);
        assertThat(ingested.eventType()).isEqualTo("UsageIngested");
        assertThat(ingested.eventVersion()).isEqualTo(1);
        assertThat(ingested.owner()).isEqualTo("contract-asset-management");
        assertThat(ingested.expectedProducer()).isEqualTo("contract-asset-management");
        assertThat(ingested.topic()).isEqualTo(KafkaTopics.USAGE_INGESTED);
        assertThat(ingested.status()).isEqualTo(Status.PUBLISHED);
        assertThat(ingested.isPublished()).isTrue();
        assertThat(ingested.kind()).isEqualTo(Kind.EVENT);
        assertThat(ingested.payloadClass()).isEqualTo(UsageIngestedEvent.class);

        EventContract rated = EventContractRegistry.forTopic(KafkaTopics.USAGE_RATED).orElse(null);
        assertThat(rated).isEqualTo(EventContractRegistry.USAGE_RATED_V1);
        assertThat(rated.eventType()).isEqualTo("UsageRated");
        assertThat(rated.eventVersion()).isEqualTo(1);
        assertThat(rated.owner()).isEqualTo("contract-asset-management");
        assertThat(rated.expectedProducer()).isEqualTo("contract-asset-management");
        assertThat(rated.topic()).isEqualTo(KafkaTopics.USAGE_RATED);
        assertThat(rated.status()).isEqualTo(Status.PUBLISHED);
        assertThat(rated.isPublished()).isTrue();
        assertThat(rated.kind()).isEqualTo(Kind.EVENT);
        assertThat(rated.payloadClass()).isEqualTo(UsageRatedEvent.class);
    }

    @Test
    @DisplayName("UsageIngestedEvent JSON round-trip preserves all 14 fields including Instants and BigDecimal scale")
    void usageIngestedRoundTripPreservesPrecision() throws Exception {
        UsageIngestedEvent event = new UsageIngestedEvent(
                "UsageIngested",
                1,
                "11111111-1111-4111-8111-111111111111",
                "idem-meter-2026-12-01-0001",
                "22222222-2222-4222-8222-222222222222",
                "33333333-3333-4333-8333-333333333333",
                "44444444-4444-4444-8444-444444444444",
                "API_CALLS",
                new BigDecimal("123456.7890"),
                "REQUESTS",
                Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-11-30T23:59:59Z"),
                Instant.parse("2026-12-02T08:15:30Z"),
                "telemetry-gateway"
        );

        String json = MAPPER.writeValueAsString(event);
        UsageIngestedEvent read = MAPPER.readValue(json, UsageIngestedEvent.class);

        assertThat(read).isEqualTo(event);
        assertThat(read.quantity()).isEqualTo(new BigDecimal("123456.7890"));
        assertThat(read.quantity().scale()).isEqualTo(4);

        JsonNode tree = MAPPER.readTree(json);
        assertThat(tree.get("eventType").asText()).isEqualTo("UsageIngested");
        assertThat(tree.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(tree.get("windowStart").asText()).isEqualTo("2026-11-01T00:00:00Z");
        assertThat(tree.get("windowEnd").asText()).isEqualTo("2026-11-30T23:59:59Z");
        assertThat(tree.get("ingestedAt").asText()).isEqualTo("2026-12-02T08:15:30Z");
    }

    @Test
    @DisplayName("UsageRatedEvent JSON round-trip preserves all 17 fields including LocalDates, Instant, and BigDecimal scale")
    void usageRatedRoundTripPreservesPrecision() throws Exception {
        UsageRatedEvent event = new UsageRatedEvent(
                "UsageRated",
                1,
                "55555555-5555-4555-8555-555555555555",
                "22222222-2222-4222-8222-222222222222",
                "33333333-3333-4333-8333-333333333333",
                "44444444-4444-4444-8444-444444444444",
                "API_CALLS",
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 30),
                new BigDecimal("250000.5000"),
                new BigDecimal("1842.75"),
                "USD",
                "GRADUATED",
                "66666666-6666-4666-8666-666666666666",
                2,
                "a3f1c2d4e5b67890a3f1c2d4e5b67890a3f1c2d4e5b67890a3f1c2d4e5b67890",
                Instant.parse("2026-12-02T09:00:00Z")
        );

        String json = MAPPER.writeValueAsString(event);
        UsageRatedEvent read = MAPPER.readValue(json, UsageRatedEvent.class);

        assertThat(read).isEqualTo(event);
        assertThat(read.totalQuantity()).isEqualTo(new BigDecimal("250000.5000"));
        assertThat(read.totalQuantity().scale()).isEqualTo(4);
        assertThat(read.ratedAmount()).isEqualTo(new BigDecimal("1842.75"));
        assertThat(read.ratedAmount().scale()).isEqualTo(2);

        JsonNode tree = MAPPER.readTree(json);
        assertThat(tree.get("eventType").asText()).isEqualTo("UsageRated");
        assertThat(tree.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(tree.get("billingPeriodStart").asText()).isEqualTo("2026-11-01");
        assertThat(tree.get("billingPeriodEnd").asText()).isEqualTo("2026-11-30");
        assertThat(tree.get("ratedAt").asText()).isEqualTo("2026-12-02T09:00:00Z");
    }

    @Test
    @DisplayName("null fields are omitted from serialized JSON (NON_NULL) for both usage events")
    void nullFieldsAreOmittedFromJson() throws Exception {
        UsageIngestedEvent ingested = new UsageIngestedEvent(
                "UsageIngested",
                1,
                "11111111-1111-4111-8111-111111111111",
                "idem-002",
                "22222222-2222-4222-8222-222222222222",
                "33333333-3333-4333-8333-333333333333",
                null,
                "STORAGE_GB",
                new BigDecimal("10.0000"),
                "GB",
                Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-01T23:59:59Z"),
                Instant.parse("2026-12-02T00:01:00Z"),
                null
        );

        JsonNode ingestedTree = MAPPER.readTree(MAPPER.writeValueAsString(ingested));
        assertThat(ingestedTree.has("contractId")).isFalse();
        assertThat(ingestedTree.has("sourceSystem")).isFalse();
        assertThat(ingestedTree.get("metricCode").asText()).isEqualTo("STORAGE_GB");

        UsageRatedEvent rated = new UsageRatedEvent(
                "UsageRated",
                1,
                "55555555-5555-4555-8555-555555555555",
                "22222222-2222-4222-8222-222222222222",
                "33333333-3333-4333-8333-333333333333",
                null,
                "STORAGE_GB",
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("10.0000"),
                new BigDecimal("25.00"),
                "USD",
                "STAIRSTEP",
                null,
                null,
                "deadbeef",
                Instant.parse("2027-01-01T00:05:00Z")
        );

        JsonNode ratedTree = MAPPER.readTree(MAPPER.writeValueAsString(rated));
        assertThat(ratedTree.has("contractId")).isFalse();
        assertThat(ratedTree.has("rateScheduleUuid")).isFalse();
        assertThat(ratedTree.has("rateScheduleVersion")).isFalse();
        assertThat(ratedTree.get("tierModel").asText()).isEqualTo("STAIRSTEP");
    }

    @Test
    @DisplayName("both usage events tolerate unknown additive fields under FAIL_ON_UNKNOWN_PROPERTIES")
    void toleratesUnknownAdditiveFields() throws Exception {
        String ingestedJson = """
                {
                  "eventType": "UsageIngested",
                  "eventVersion": 1,
                  "usageRecordId": "11111111-1111-4111-8111-111111111111",
                  "idempotencyKey": "idem-future-1",
                  "tenantId": "22222222-2222-4222-8222-222222222222",
                  "subscriptionId": "33333333-3333-4333-8333-333333333333",
                  "metricCode": "API_CALLS",
                  "quantity": 42.1250,
                  "unitOfMeasure": "REQUESTS",
                  "windowStart": "2026-12-01T00:00:00Z",
                  "windowEnd": "2026-12-01T23:59:59Z",
                  "ingestedAt": "2026-12-02T01:00:00Z",
                  "futureAdditiveField": "v1-compatible",
                  "nestedFuture": {"flag": true}
                }
                """;

        UsageIngestedEvent ingested = STRICT_MAPPER.readValue(ingestedJson, UsageIngestedEvent.class);
        assertThat(ingested.idempotencyKey()).isEqualTo("idem-future-1");
        assertThat(ingested.quantity()).isEqualTo(new BigDecimal("42.1250"));
        assertThat(ingested.contractId()).isNull();

        String ratedJson = """
                {
                  "eventType": "UsageRated",
                  "eventVersion": 1,
                  "ratedUsageId": "55555555-5555-4555-8555-555555555555",
                  "tenantId": "22222222-2222-4222-8222-222222222222",
                  "subscriptionId": "33333333-3333-4333-8333-333333333333",
                  "metricCode": "API_CALLS",
                  "billingPeriodStart": "2026-12-01",
                  "billingPeriodEnd": "2026-12-31",
                  "totalQuantity": 5000.0000,
                  "ratedAmount": 199.95,
                  "currencyCode": "EUR",
                  "tierModel": "VOLUME",
                  "rateScheduleVersion": 4,
                  "traceDigest": "0123456789abcdef",
                  "ratedAt": "2027-01-01T02:00:00Z",
                  "futureAdditiveField": "v1-compatible",
                  "nestedFuture": [1, 2, 3]
                }
                """;

        UsageRatedEvent rated = STRICT_MAPPER.readValue(ratedJson, UsageRatedEvent.class);
        assertThat(rated.ratedUsageId()).isEqualTo("55555555-5555-4555-8555-555555555555");
        assertThat(rated.totalQuantity()).isEqualTo(new BigDecimal("5000.0000"));
        assertThat(rated.ratedAmount()).isEqualTo(new BigDecimal("199.95"));
        assertThat(rated.tierModel()).isEqualTo("VOLUME");
        assertThat(rated.rateScheduleUuid()).isNull();
    }
}
