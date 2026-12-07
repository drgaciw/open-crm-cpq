package com.opencrm.contract.renewal;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Unit tests for {@link OutboxRenewalOpportunityEventPublisher} (DRG-462 / ADR-018 D9). */
@Tag("unit")
class OutboxRenewalOpportunityEventPublisherTest {

    @Test
    void publishesCanonicalRenewalOpportunityCreatedEventToOutboxWithExactFields() {
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        OutboxRenewalOpportunityEventPublisher publisher = new OutboxRenewalOpportunityEventPublisher(outbox);

        RenewalOpportunityCreatedPayload payload = new RenewalOpportunityCreatedPayload(
                "11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222",
                "CTR-462-1",
                "33333333-3333-4333-8333-333333333333",
                "44444444-4444-4444-8444-444444444444",
                "EXT-CUST-1",
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 12, 31),
                12,
                "USD",
                new BigDecimal("100000.00"),
                new BigDecimal("105000.00"),
                "UPLIFT_PCT",
                new BigDecimal("5.0000"),
                "CONTRACTED_NET",
                "AGREEMENT",
                false,
                false,
                "55555555-5555-4555-8555-555555555555",
                2,
                "user:admin",
                Instant.parse("2026-12-07T14:00:00Z"));

        publisher.publishCreated(payload);

        ArgumentCaptor<RenewalOpportunityCreatedEvent> eventCaptor =
                ArgumentCaptor.forClass(RenewalOpportunityCreatedEvent.class);
        verify(outbox).publish(
                eq("RenewalOpportunity"),
                eq("11111111-1111-4111-8111-111111111111"),
                eq(EventContractRegistry.RENEWAL_OPPORTUNITY_CREATED_V1),
                eventCaptor.capture());

        RenewalOpportunityCreatedEvent published = eventCaptor.getValue();
        assertThat(published.renewalOpportunityId()).isEqualTo(payload.renewalOpportunityId());
        assertThat(published.contractId()).isEqualTo(payload.contractId());
        assertThat(published.contractNumber()).isEqualTo("CTR-462-1");
        assertThat(published.tenantId()).isEqualTo(payload.tenantId());
        assertThat(published.customerAccountId()).isEqualTo(payload.customerAccountId());
        assertThat(published.customerExternalId()).isEqualTo("EXT-CUST-1");
        assertThat(published.currentEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(published.renewalStartDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(published.renewalEndDate()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(published.renewalTermMonths()).isEqualTo(12);
        assertThat(published.currencyCode()).isEqualTo("USD");
        assertThat(published.priorArr()).isEqualTo(new BigDecimal("100000.00"));
        assertThat(published.upliftedArr()).isEqualTo(new BigDecimal("105000.00"));
        assertThat(published.upliftMode()).isEqualTo("UPLIFT_PCT");
        assertThat(published.upliftPercentPoints()).isEqualTo(new BigDecimal("5.0000"));
        assertThat(published.upliftBasis()).isEqualTo("CONTRACTED_NET");
        assertThat(published.upliftPrecedenceLevel()).isEqualTo("AGREEMENT");
        assertThat(published.capApplied()).isFalse();
        assertThat(published.floorApplied()).isFalse();
        assertThat(published.renewalPolicyId()).isEqualTo("55555555-5555-4555-8555-555555555555");
        assertThat(published.renewalPolicyVersion()).isEqualTo(2);
        assertThat(published.createdBy()).isEqualTo("user:admin");
        assertThat(published.createdAt()).isEqualTo(Instant.parse("2026-12-07T14:00:00Z"));
    }
}
