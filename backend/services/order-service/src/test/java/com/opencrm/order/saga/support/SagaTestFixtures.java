package com.opencrm.order.saga.support;

import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Factory methods for realistic {@link QuoteAcceptedEvent} v1 fixtures.
 */
public final class SagaTestFixtures {

    private SagaTestFixtures() {
    }

    public static QuoteAcceptedEvent quoteAccepted(String quoteId, String tenantId, boolean requiresContract) {
        QuoteAcceptedEvent event = new QuoteAcceptedEvent(
                quoteId,
                Instant.parse("2026-12-07T12:00:00Z"),
                "cust-001",
                new BigDecimal("24000.00"),
                "USD"
        );
        event.setEventType(QuoteAcceptedEvent.EVENT_TYPE);
        event.setEventVersion(QuoteAcceptedEvent.EVENT_VERSION);
        event.setTenantId(tenantId);
        event.setDeal(QuoteAcceptedEvent.DealSnapshot.builder()
                .dealExternalId("deal-" + quoteId)
                .dealType("NEW")
                .build());
        event.setLineItems(List.of(
                QuoteAcceptedEvent.LineItemSnapshot.builder()
                        .lineUuid(UUID.randomUUID().toString())
                        .productExternalId("PROD-SAAS-PRO")
                        .productName("SaaS Pro Seat")
                        .productType("SUBSCRIPTION")
                        .quantity(10)
                        .unitPrice(new BigDecimal("200.00"))
                        .netPrice(new BigDecimal("200.00"))
                        .extendedAmount(new BigDecimal("24000.00"))
                        .billingFrequency("MONTHLY")
                        .sortOrder(1)
                        .build()
        ));
        if (requiresContract) {
            event.setConfiguration(QuoteAcceptedEvent.ConfigurationSnapshot.builder()
                    .configurationId("cfg-" + quoteId)
                    .attributes(Map.of(DefaultContractRequirementPolicy.REQUIRES_CONTRACT_ATTRIBUTE, "true"))
                    .build());
        }
        return event;
    }

    public static QuoteAcceptedEvent quoteAcceptedWithoutLineItems(String quoteId, String tenantId) {
        QuoteAcceptedEvent event = quoteAccepted(quoteId, tenantId, false);
        event.setLineItems(null);
        return event;
    }
}
