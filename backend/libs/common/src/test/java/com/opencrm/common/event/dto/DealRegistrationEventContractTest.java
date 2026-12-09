package com.opencrm.common.event.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventContractRegistry.Status;
import com.opencrm.common.event.KafkaTopics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-498 / BC-16-03 (`DEC-032`): verifies JSON round-trip serialization, unknown-property tolerance,
 * null omission, and {@link EventContractRegistry} {@code Status.RESERVED} registration for
 * {@link DealRegisteredEvent} and {@link RegistrationApprovedEvent}.
 */
@DisplayName("DRG-498: Partner deal registration event DTOs and PUBLISHED registry contracts")
class DealRegistrationEventContractTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Test
    @DisplayName("DealRegisteredEvent round-trips through JSON and ignores unknown fields")
    void dealRegisteredEventRoundTrips() throws Exception {
        UUID regId = UUID.fromString("11111111-1111-4111-8111-111111111111");
        Instant registeredAt = Instant.parse("2026-12-09T16:00:00Z");
        DealRegisteredEvent original = new DealRegisteredEvent(
                regId,
                "tenant-acme",
                42L,
                "partner-007",
                "Acme Enterprise Expansion",
                new BigDecimal("125000.00"),
                "USD",
                true,
                "partner-user-1",
                registeredAt
        );

        String json = objectMapper.writeValueAsString(original);
        DealRegisteredEvent restored = objectMapper.readValue(json, DealRegisteredEvent.class);
        assertThat(restored).isEqualTo(original);

        // Forward compatibility: unknown wire properties are ignored cleanly
        String withExtraField = json.substring(0, json.length() - 1) + ",\"futureField\":\"ignored\"}";
        assertThat(objectMapper.readValue(withExtraField, DealRegisteredEvent.class)).isEqualTo(original);
    }

    @Test
    @DisplayName("RegistrationApprovedEvent round-trips through JSON, omits null optional fields, and ignores unknown fields")
    void registrationApprovedEventRoundTrips() throws Exception {
        UUID regId = UUID.fromString("22222222-2222-4222-8222-222222222222");
        Instant approvedAt = Instant.parse("2026-12-09T16:15:00Z");
        RegistrationApprovedEvent original = new RegistrationApprovedEvent(
                regId,
                "tenant-acme",
                42L,
                "partner-007",
                "channel-mgr-1",
                "Verified no active direct conflict",
                approvedAt
        );

        String json = objectMapper.writeValueAsString(original);
        assertThat(objectMapper.readValue(json, RegistrationApprovedEvent.class)).isEqualTo(original);

        RegistrationApprovedEvent withoutNotes = new RegistrationApprovedEvent(
                regId, "tenant-acme", 42L, "partner-007", "channel-mgr-1", null, approvedAt);
        String compactJson = objectMapper.writeValueAsString(withoutNotes);
        assertThat(compactJson).doesNotContain("\"notes\"");

        String withExtraField = compactJson.substring(0, compactJson.length() - 1) + ",\"extra\":123}";
        assertThat(objectMapper.readValue(withExtraField, RegistrationApprovedEvent.class)).isEqualTo(withoutNotes);
    }

    @Test
    @DisplayName("DEAL_REGISTERED_V1 and REGISTRATION_APPROVED_V1 are registered as Status.PUBLISHED owned by crm-service")
    void contractsAreRegisteredAsPublishedForCrmService() {
        EventContract dealRegistered = EventContractRegistry.forTopic(KafkaTopics.DEAL_REGISTERED).orElseThrow();
        assertThat(dealRegistered).isEqualTo(EventContractRegistry.DEAL_REGISTERED_V1);
        assertThat(dealRegistered.eventType()).isEqualTo("DealRegistered");
        assertThat(dealRegistered.eventVersion()).isEqualTo(1);
        assertThat(dealRegistered.owner()).isEqualTo("crm-service");
        assertThat(dealRegistered.expectedProducer()).isEqualTo("crm-service");
        assertThat(dealRegistered.topic()).isEqualTo("cpq.crm.deal.registered");
        assertThat(dealRegistered.payloadClass()).isEqualTo(DealRegisteredEvent.class);
        assertThat(dealRegistered.status()).isEqualTo(Status.PUBLISHED);
        assertThat(dealRegistered.isPublished()).isTrue();

        EventContract registrationApproved =
                EventContractRegistry.forTopic(KafkaTopics.REGISTRATION_APPROVED).orElseThrow();
        assertThat(registrationApproved).isEqualTo(EventContractRegistry.REGISTRATION_APPROVED_V1);
        assertThat(registrationApproved.eventType()).isEqualTo("RegistrationApproved");
        assertThat(registrationApproved.eventVersion()).isEqualTo(1);
        assertThat(registrationApproved.owner()).isEqualTo("crm-service");
        assertThat(registrationApproved.expectedProducer()).isEqualTo("crm-service");
        assertThat(registrationApproved.topic()).isEqualTo("cpq.crm.registration.approved");
        assertThat(registrationApproved.payloadClass()).isEqualTo(RegistrationApprovedEvent.class);
        assertThat(registrationApproved.status()).isEqualTo(Status.PUBLISHED);
        assertThat(registrationApproved.isPublished()).isTrue();
    }
}
