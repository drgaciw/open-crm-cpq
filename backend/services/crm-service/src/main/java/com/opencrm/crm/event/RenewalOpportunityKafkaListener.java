package com.opencrm.crm.event;

import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Kafka consumer for CAM {@code cpq.contract.renewal-opportunity.created} events (DRG-462 / BC-07-05 Slice 3).
 *
 * <p>Off by default ({@code opencrm.crm.renewal-opportunity.kafka.enabled=false}), mirroring
 * {@link QuoteAcceptedKafkaListener}. Turn on together with {@code contract-asset-management}'s outbox relay.
 *
 * <p>Error handling:
 * <ul>
 *   <li>Blank or unreadable JSON payloads throw {@link NonRetryableEventException} (DLT, no retries).</li>
 *   <li>Payloads missing required identifiers ({@code renewalOpportunityId}, {@code contractId}, or
 *       {@code currentEndDate}) throw {@link NonRetryableEventException}.</li>
 *   <li>Transient database failures propagate so the shared Kafka error handler retries them.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "opencrm.crm.renewal-opportunity.kafka.enabled", havingValue = "true")
public class RenewalOpportunityKafkaListener {

    public static final String CONSUMER_GROUP = "crm-service";

    private final ObjectMapper objectMapper;
    private final RenewalOpportunityDealProcessor processor;

    @KafkaListener(topics = KafkaTopics.RENEWAL_OPPORTUNITY_CREATED, groupId = CONSUMER_GROUP)
    public void onRenewalOpportunityCreated(String payload) {
        RenewalOpportunityCreatedEvent event = parseAndValidate(payload);
        RenewalOpportunityOutcome outcome = processor.createRenewalDeal(event);
        log.debug("Processed RenewalOpportunityCreated {} with outcome {}", event.renewalOpportunityId(), outcome);
    }

    private RenewalOpportunityCreatedEvent parseAndValidate(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new NonRetryableEventException("Blank RenewalOpportunityCreated payload");
        }
        RenewalOpportunityCreatedEvent event;
        try {
            event = objectMapper.readValue(payload, RenewalOpportunityCreatedEvent.class);
        } catch (JacksonException e) {
            throw new NonRetryableEventException("Unreadable RenewalOpportunityCreated event", e);
        }
        if (event == null
                || isBlank(event.renewalOpportunityId())
                || isBlank(event.contractId())
                || event.currentEndDate() == null) {
            throw new NonRetryableEventException(
                    "RenewalOpportunityCreated event missing required renewalOpportunityId, contractId, or currentEndDate");
        }
        return event;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
