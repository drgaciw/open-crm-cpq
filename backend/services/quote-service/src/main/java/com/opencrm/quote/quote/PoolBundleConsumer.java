package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.BundleComposedEvent;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.TreeSet;

@Component
@ConditionalOnProperty(name = "opencrm.pricing.pooling.enabled", havingValue = "true")
@RequiredArgsConstructor
class PoolBundleConsumer {
    private final PoolBundleCatalog catalog;
    private final ObjectMapper mapper;

    @KafkaListener(topics = KafkaTopics.BUNDLE_COMPOSED, groupId = "quote-service-pool-bundles")
    @Transactional
    public void composed(ConsumerRecord<String, String> record) {
        var contract = EventContractRegistry.BUNDLE_COMPOSED_V1;
        if (!contract.topic().equals(record.topic())
                || !contract.producer().equals(EventHeaders.value(record, EventHeaders.PRODUCER))
                || !contract.eventType().equals(EventHeaders.value(record, EventHeaders.EVENT_TYPE))
                || !Integer.toString(contract.eventVersion()).equals(EventHeaders.value(record, EventHeaders.EVENT_VERSION))) {
            throw new NonRetryableEventException("Unexpected bundle composition contract");
        }
        try {
            var event = mapper.readValue(record.value(), BundleComposedEvent.class);
            if (event == null || blank(event.getTenantId()) || blank(event.getBundleId())
                    || event.getComposedAt() == null || event.getComponents() == null) {
                throw new NonRetryableEventException("Incomplete bundle definition");
            }
            var skus = new TreeSet<String>();
            for (var component : event.getComponents()) {
                if (component == null || blank(component.getSku()) || blank(component.getCatalogVersionId())) {
                    throw new NonRetryableEventException("Unpinned component");
                }
                skus.add(component.getSku());
            }
            catalog.replace(event.getTenantId(), event.getBundleId(), event.getComposedAt(), mapper.writeValueAsString(skus));
        } catch (IOException e) {
            throw new NonRetryableEventException("Invalid bundle composition", e);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
