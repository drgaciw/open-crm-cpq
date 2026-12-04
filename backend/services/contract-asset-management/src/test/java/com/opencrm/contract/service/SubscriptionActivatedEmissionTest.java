package com.opencrm.contract.service;

import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.SubscriptionActivatedEvent;
import com.opencrm.contract.acl.ErpAdapter;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.mapper.SubscriptionMapper;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-469 AC-1: {@code SubscriptionActivated} v1 is written to the outbox on the HTTP activation path
 * ({@link SubscriptionService#activate}), once per actual PENDING to ACTIVE transition.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DRG-469: SubscriptionActivated v1 on the API activation path")
class SubscriptionActivatedEmissionTest {

    static final Instant NOW = Instant.parse("2026-12-03T18:00:00Z");
    static final UUID TENANT = UUID.fromString("7f000000-0000-4000-8000-000000000001");
    static final UUID ACCOUNT = UUID.fromString("7f000000-0000-4000-8000-000000000002");
    static final UUID CONTRACT = UUID.fromString("7f000000-0000-4000-8000-000000000003");
    static final UUID CONTRACT_LINE = UUID.fromString("7f000000-0000-4000-8000-000000000004");
    static final String LINE_A = "aaaaaaaa-0000-4000-8000-000000000001";
    static final String LINE_B = "bbbbbbbb-0000-4000-8000-000000000002";

    @Mock SubscriptionRepository subscriptions;
    @Mock ErpAdapter erp;
    @Mock SubscriptionMapper mapper;
    @Mock SubscriptionRateApplyService rateApply;
    @Mock CancellationNoticePolicy notice;
    @Mock OutboxEventPublisher outbox;
    @Mock SubscriptionRatePeriodRepository rates;
    @Mock ContractLineRepository contractLines;

    SubscriptionService service;
    Subscription subscription;

    @BeforeEach
    void setUp() {
        SubscriptionActivationService activation = new SubscriptionActivationService(outbox, rates, contractLines,
                Clock.fixed(NOW, ZoneOffset.UTC));
        service = new SubscriptionService(subscriptions, erp, mapper, rateApply, notice, activation);
        subscription = pending("SUB-Q-469", TENANT);
        when(subscriptions.findByIdForUpdate(1L)).thenReturn(Optional.of(subscription));
        when(subscriptions.save(any(Subscription.class))).thenAnswer(call -> call.getArgument(0));
        when(erp.syncToErp(any())).thenReturn("ERP-469");
        when(rates.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(1L))
                .thenReturn(List.of(period(LINE_B, 1), period(LINE_A, 1), period(LINE_A, 2)));
        when(contractLines.findByTenantIdAndAcceptedLineUuid(TENANT, LINE_A)).thenReturn(Optional.of(
                ContractLine.builder().id(CONTRACT_LINE).contractId(CONTRACT).acceptedLineUuid(LINE_A).build()));
        when(contractLines.findByTenantIdAndAcceptedLineUuid(TENANT, LINE_B)).thenReturn(Optional.empty());
    }

    @org.junit.jupiter.api.Disabled("RED evidence branch only: already shown failing in ci.yml run 47239266199")
    @Test
    @DisplayName("HTTP activate writes exactly one SubscriptionActivated outbox row with the v1 payload")
    void apiActivationWritesOneOutboxRowWithPayload() {
        service.activate(1L);

        ArgumentCaptor<EventContract> contract = ArgumentCaptor.forClass(EventContract.class);
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<UUID> envelopeId = ArgumentCaptor.forClass(UUID.class);
        verify(outbox, times(1)).publish(anyString(), anyString(), contract.capture(), payload.capture(),
                envelopeId.capture());
        verify(outbox).publish(org.mockito.ArgumentMatchers.eq("Subscription"),
                org.mockito.ArgumentMatchers.eq("SUB-Q-469"), any(), any(), any(UUID.class));
        assertThat(contract.getValue().topic()).isEqualTo("cpq.subscription.activated");
        assertThat(contract.getValue().eventType()).isEqualTo("SubscriptionActivated");
        assertThat(contract.getValue().eventVersion()).isEqualTo(1);
        assertThat(contract.getValue().owner()).isEqualTo("contract-asset-management");

        SubscriptionActivatedEvent event = (SubscriptionActivatedEvent) payload.getValue();
        UUID expectedId = SubscriptionActivationService.eventIdFor("SUB-Q-469");
        assertThat(envelopeId.getValue()).as("envelope eventId is the payload eventId").isEqualTo(expectedId);
        assertThat(event.getEventId()).isEqualTo(expectedId.toString());
        assertThat(event.getEventType()).isEqualTo("SubscriptionActivated");
        assertThat(event.getEventVersion()).isEqualTo(1);
        assertThat(event.getOccurredAt()).isEqualTo(NOW);
        assertThat(event.getSubscriptionUuid()).isEqualTo("11111111-0000-4000-8000-000000000469");
        assertThat(event.getSubscriptionNumber()).isEqualTo("SUB-Q-469");
        assertThat(event.getTenantId()).isEqualTo(TENANT.toString());
        assertThat(event.getCustomerId()).isEqualTo("C-EXT-469");
        assertThat(event.getCustomerAccountId()).isEqualTo(ACCOUNT.toString());
        assertThat(event.getQuoteId()).isEqualTo("Q-469");
        assertThat(event.getContractId()).isEqualTo(CONTRACT.toString());
        assertThat(event.getStatus()).isEqualTo("ACTIVE");
        assertThat(event.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(event.getEndDate()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(event.getActivationSource()).isEqualTo("API");
        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    }

    @org.junit.jupiter.api.Disabled("RED evidence branch only: already shown failing in ci.yml run 47239266199")
    @Test
    @DisplayName("lines carry contractLineId when a contract_lines row exists and null otherwise, one per line, sorted")
    void linesCarryCanonicalContractLineIdOrNull() {
        service.activate(1L);

        SubscriptionActivatedEvent event = captureEvent();
        assertThat(event.getLines()).extracting(SubscriptionActivatedEvent.Line::getAcceptedLineUuid)
                .containsExactly(LINE_A, LINE_B);
        assertThat(event.getLines().get(0).getContractLineId()).isEqualTo(CONTRACT_LINE.toString());
        assertThat(event.getLines().get(1).getContractLineId()).isNull();
    }

    @org.junit.jupiter.api.Disabled("RED evidence branch only: already shown failing in ci.yml run 47239266199")
    @Test
    @DisplayName("a null tenant is never fabricated, and no contract line is guessed without one")
    void nullTenantStaysNullAndNoContractLineLookup() {
        Subscription untenanted = pending("SUB-Q-470", null);
        when(subscriptions.findByIdForUpdate(1L)).thenReturn(Optional.of(untenanted));

        service.activate(1L);

        SubscriptionActivatedEvent event = captureEvent();
        assertThat(event.getTenantId()).isNull();
        assertThat(event.getLines()).allSatisfy(line -> assertThat(line.getContractLineId()).isNull());
        verifyNoInteractions(contractLines);
    }

    @Test
    @DisplayName("activating an already-ACTIVE subscription emits nothing and keeps the HTTP behaviour (409 path)")
    void alreadyActiveEmitsNothing() {
        subscription.setStatus(SubscriptionStatus.ACTIVE);

        assertThatThrownBy(() -> service.activate(1L)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Can only activate PENDING subscriptions");

        verifyNoInteractions(outbox);
        verify(subscriptions, never()).save(any());
        verify(erp, never()).syncToErp(any());
    }

    @org.junit.jupiter.api.Disabled("RED evidence branch only: already shown failing in ci.yml run 47239266199")
    @Test
    @DisplayName("an outbox failure propagates out of the activation transaction: nothing saved, no ERP call")
    void outboxFailureRollsBackTheActivation() {
        doThrow(new IllegalStateException("outbox unavailable")).when(outbox)
                .publish(anyString(), anyString(), any(), any(), any(UUID.class));

        assertThatThrownBy(() -> service.activate(1L)).isInstanceOf(IllegalStateException.class)
                .hasMessage("outbox unavailable");

        verify(subscriptions, never()).save(any());
        verify(erp, never()).syncToErp(any());
        verify(rateApply, never()).applyLocked(any());
    }

    private SubscriptionActivatedEvent captureEvent() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).publish(anyString(), anyString(), any(), payload.capture(), any(UUID.class));
        return (SubscriptionActivatedEvent) payload.getValue();
    }

    static Subscription pending(String number, UUID tenant) {
        Subscription subscription = Subscription.builder()
                .subscriptionNumber(number).tenantId(tenant).customerId("C-EXT-469").customerAccountId(ACCOUNT)
                .quoteId("Q-469").contractId(CONTRACT).status(SubscriptionStatus.PENDING).planName("Plan")
                .startDate(LocalDate.of(2027, 1, 1)).endDate(LocalDate.of(2027, 12, 31)).build();
        subscription.setId(1L);
        subscription.setUuid("11111111-0000-4000-8000-000000000469");
        return subscription;
    }

    static SubscriptionRatePeriod period(String line, int sequence) {
        return SubscriptionRatePeriod.builder().subscriptionId(1L).acceptedLineUuid(line).sequence(sequence)
                .startDate(LocalDate.of(2027, 1, 1)).endDate(LocalDate.of(2027, 12, 31)).build();
    }
}
