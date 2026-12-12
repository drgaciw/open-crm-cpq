package com.opencrm.crm.partner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.OutboxStatus;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerOnboardedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Transactional outbox writer for {@code PartnerOnboarded} events (DRG-496 / BC-16-01).
 * Persists an {@link OutboxEvent} row inside the caller's database transaction for relay delivery.
 */
@Component
@RequiredArgsConstructor
public class PartnerOnboardingEventPublisher {

    public static final String PARTNER_ONBOARDED_TOPIC = "crm.partner.onboarded";
    public static final String AGGREGATE_TYPE = "PartnerAccount";
    private static final int EVENT_VERSION = 1;

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public void publishPartnerOnboarded(PartnerOnboardedEvent event, String actorId) {
        Objects.requireNonNull(event, "event");
        try {
            String payload = objectMapper.writeValueAsString(event);
            String eventId = event.eventId().toString();
            EventCorrelation.Context correlation = EventCorrelation.current().orElse(null);
            String correlationId = correlation != null && correlation.correlationId() != null
                    ? correlation.correlationId()
                    : eventId;
            String actor = actorId == null || actorId.isBlank() ? null : "user:" + actorId;

            OutboxEvent row = OutboxEvent.builder()
                    .uuid(eventId)
                    .aggregateType(AGGREGATE_TYPE)
                    .aggregateId(event.partnerAccountId().toString())
                    .eventType(PARTNER_ONBOARDED_TOPIC)
                    .topic(PARTNER_ONBOARDED_TOPIC)
                    .eventVersion(EVENT_VERSION)
                    .correlationId(correlationId)
                    .causationId(correlation != null ? correlation.causationId() : null)
                    .actor(actor)
                    .payload(payload)
                    .published(false)
                    .status(OutboxStatus.PENDING)
                    .retryCount(0)
                    .build();
            outboxEventRepository.save(Objects.requireNonNull(row));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize PartnerOnboarded event payload", ex);
        }
    }
}
