package com.opencrm.crm.deal;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.DealClosedEvent;
import com.opencrm.common.event.dto.DealStageChangedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.event.QuoteAcceptedChannelMetrics;
import com.opencrm.crm.event.QuoteAcceptedDealProcessor;
import com.opencrm.crm.event.QuoteAcceptedEventListener;
import com.opencrm.crm.event.QuoteAcceptedKafkaListener;
import com.opencrm.crm.event.QuoteAcceptedOutcome;
import com.opencrm.crm.fx.FxProperties;
import com.opencrm.crm.fx.FxRate;
import com.opencrm.crm.fx.FxRateProvider;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.outbox.CrmDomainEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.Message;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Exercise the same aggregate through the service, MapStruct update, and both acceptance adapters. */
class OpportunityClosureParityTest {
    private enum Entry { WIN, UPDATE, KAFKA, REDIS }

    private static final Instant ACCEPTED = Instant.parse("2025-12-31T22:00:00Z");
    private static final Instant PROCESSING = Instant.parse("2026-01-05T10:00:00Z");
    private static final String KAFKA_ACCEPTANCE = """
            {"deal":{"dealExternalId":"opp-7"},"quoteId":"quote-7","acceptedAt":"2025-12-31T22:00:00Z",
             "totalAmount":100.04,"currencyCode":"EUR"}
            """;
    private static final String REDIS_ACCEPTANCE = """
            {"durationInMonths":12,"dealExternalId":"opp-7","quoteUuid":"quote-7","acceptedAt":"2025-12-31T22:00:00Z",
             "totalAmount":100.04,"currency":"EUR"}
            """;

    private final DealRepository deals = mock(DealRepository.class);
    private final FxRateProvider rates = mock(FxRateProvider.class);
    private final KafkaInbox inbox = mock(KafkaInbox.class);
    private final OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
    private final QuoteAcceptedChannelMetrics metrics = mock(QuoteAcceptedChannelMetrics.class);
    private final Set<String> claims = new HashSet<>();
    private final Deal deal = Deal.builder().id(7L).uuid("opp-7").name("Renewal")
            .stage(DealStage.PROPOSAL).probability(60).amount(new BigDecimal("80.00")).currency("USD").build();
    private DealService service;
    private QuoteAcceptedKafkaListener kafka;
    private QuoteAcceptedEventListener redis;

    @BeforeEach
    void wire() {
        var fx = new DealCurrencyConverter(rates, new FxProperties("USD"), Clock.fixed(PROCESSING, ZoneOffset.UTC));
        var events = new CrmDomainEvents(outbox);
        service = new DealService(deals, mock(ContactRepository.class), mock(OrganizationRepository.class),
                Mappers.getMapper(DealMapper.class), fx, events);
        var processor = new QuoteAcceptedDealProcessor(deals, inbox, fx, events);
        var mapper = JsonMapper.builder().findAndAddModules().build();
        kafka = new QuoteAcceptedKafkaListener(mapper, processor, metrics);
        redis = new QuoteAcceptedEventListener(mapper, processor, metrics);
        when(deals.findById(7L)).thenReturn(Optional.of(deal));
        when(deals.findByUuid("opp-7")).thenReturn(Optional.of(deal));
        when(deals.save(deal)).thenReturn(deal);
        when(inbox.claimKey(anyString(), anyString())).thenAnswer(call ->
                claims.add(call.getArgument(0) + "/" + call.getArgument(1)));
        when(rates.findRate("EUR", "USD", ACCEPTED)).thenReturn(Optional.of(
                new FxRate("EUR", "USD", new BigDecimal("1.125"), ACCEPTED, "MANUAL")));
        when(rates.findRate("EUR", "USD", PROCESSING)).thenReturn(Optional.of(
                new FxRate("EUR", "USD", new BigDecimal("1.25"), PROCESSING, "MANUAL")));
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    void winRecordsOneClosureAndFreezesAtTheApplicableRate(Entry entry) {
        boolean manual = entry == Entry.WIN || entry == Entry.UPDATE;
        if (manual) {
            deal.setAcceptedQuoteId("quote-7");
            deal.setAmount(new BigDecimal("100.04"));
            deal.setCurrency("EUR");
        }
        switch (entry) {
            case WIN -> service.win(7L);
            case UPDATE -> service.update(7L, DealUpdateRequest.builder().stage(DealStage.WON).build());
            case KAFKA -> kafka.onQuoteAccepted(KAFKA_ACCEPTANCE);
            case REDIS -> deliverRedis(REDIS_ACCEPTANCE);
        }

        assertThat(deal.getStage()).isEqualTo(DealStage.WON);
        assertThat(deal.getAcceptedQuoteId()).isEqualTo("quote-7");
        assertThat(deal.getProbability()).isEqualTo(100);
        assertThat(deal.getCurrency()).isEqualTo("EUR");
        assertThat(deal.getAmount()).isEqualByComparingTo("100.04");
        assertThat(deal.getWeightedAmount()).isEqualByComparingTo("100.04");
        assertThat(deal.getBaseCurrency()).isEqualTo("USD");
        assertThat(deal.getBaseAmount()).isEqualByComparingTo(manual ? "125.05" : "112.55");
        assertThat(deal.getBaseWeightedAmount()).isEqualByComparingTo(deal.getBaseAmount());
        assertThat(deal.getFxRateAsOf()).isEqualTo(manual ? PROCESSING : ACCEPTED);
        assertThat(deal.getWonAt()).isNotNull();
        if (!manual) {
            assertThat(deal.getWonAt()).isEqualTo(ACCEPTED);
        }
        assertThat(deal.getLostAt()).isNull();
        assertSingleClosure(DealStage.WON, deal.getWonAt(), null);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void manualWinAndUpdateBothRejectMissingAcceptance(String missingId) {
        deal.setAcceptedQuoteId(missingId);
        assertThatThrownBy(() -> service.win(7L)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE"));
        assertThatThrownBy(() -> service.update(7L, DealUpdateRequest.builder().stage(DealStage.WON).build()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE"));
        verify(deals, never()).save(any());
        verifyNoInteractions(rates, outbox);
    }

    @Test
    void invalidKafkaIdentityAndUnlinkedRedisMessageCannotClaimOrClose() {
        assertThatThrownBy(() -> kafka.onQuoteAccepted("""
                {"deal":{"dealExternalId":"opp-7"},"quoteId":" "}
                """)).isInstanceOf(NonRetryableEventException.class);
        deliverRedis("""
                {"durationInMonths":12,"dealExternalId":" ","quoteUuid":"quote-7"}
                """);
        assertThat(deal.getStage()).isEqualTo(DealStage.PROPOSAL);
        verify(metrics).record("redis", QuoteAcceptedOutcome.NO_DEAL);
        verifyNoInteractions(inbox, deals, rates, outbox);
    }

    @Test
    void missingDealCanRecoverOnRedisAndKafkaReplayCannotRevalueIt() {
        when(deals.findByUuid("opp-7")).thenReturn(Optional.empty()).thenReturn(Optional.of(deal));
        kafka.onQuoteAccepted(KAFKA_ACCEPTANCE);
        verify(metrics).record("kafka", QuoteAcceptedOutcome.DEAL_NOT_FOUND);
        assertThat(claims).isEmpty();
        verifyNoInteractions(outbox, rates);

        deliverRedis(REDIS_ACCEPTANCE);
        kafka.onQuoteAccepted("""
                {"deal":{"dealExternalId":"opp-7"},"quoteId":"quote-7","totalAmount":999,"currencyCode":"USD"}
                """);
        verify(metrics).record("redis", QuoteAcceptedOutcome.APPLIED);
        verify(metrics).record("kafka", QuoteAcceptedOutcome.DUPLICATE);
        assertThat(claims).containsExactly("crm-quote-accepted/quote-7");
        assertThat(deal.getAmount()).isEqualByComparingTo("100.04");
        assertThat(deal.getBaseAmount()).isEqualByComparingTo("112.55");
        assertThat(deal.getWonAt()).isEqualTo(ACCEPTED);
        verify(rates).findRate("EUR", "USD", ACCEPTED);
        verifyNoMoreInteractions(rates);
        assertSingleClosure(DealStage.WON, ACCEPTED, null);
    }

    @Test
    void manualCommandsCannotReverseOrRevalueAQuoteWin() {
        kafka.onQuoteAccepted(KAFKA_ACCEPTANCE);
        assertThatThrownBy(() -> service.win(7L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.lose(7L, new DealLoseRequest("Late loss"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.update(7L, DealUpdateRequest.builder().currency("GBP").build()))
                .isInstanceOf(BusinessException.class);
        assertThat(deal.getStage()).isEqualTo(DealStage.WON);
        assertThat(deal.getBaseAmount()).isEqualByComparingTo("112.55");
        assertSingleClosure(DealStage.WON, ACCEPTED, null);
    }

    @Test
    void manualLossFreezesZeroWeightedAmountAndRefusesLaterWin() {
        service.lose(7L, new DealLoseRequest("Budget withdrawn"));
        assertThatThrownBy(() -> service.win(7L)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("INVALID_STATE_TRANSITION"));
        assertThat(deal.getStage()).isEqualTo(DealStage.LOST);
        assertThat(deal.getProbability()).isZero();
        assertThat(deal.getWeightedAmount()).isZero();
        assertThat(deal.getBaseWeightedAmount()).isZero();
        assertThat(deal.getBaseAmount()).isEqualByComparingTo("80.00");
        assertThat(deal.getWonAt()).isNull();
        assertSingleClosure(DealStage.LOST, deal.getLostAt(), "Budget withdrawn");
    }

    @Test
    void delayedAcceptanceCannotReverseManualLoss() {
        service.lose(7L, new DealLoseRequest("Budget withdrawn"));
        Instant lostAt = deal.getLostAt();
        kafka.onQuoteAccepted(KAFKA_ACCEPTANCE);
        assertThat(deal.getStage()).isEqualTo(DealStage.LOST);
        assertThat(deal.getLostAt()).isEqualTo(lostAt);
        verify(metrics).record("kafka", QuoteAcceptedOutcome.CLOSED);
        verifyNoInteractions(inbox);
        assertThat(deal.getWonAt()).isNull();
        assertThat(deal.getAcceptedQuoteId()).isNull();
        assertThat(deal.getBaseAmount()).isEqualByComparingTo("80.00");
        assertSingleClosure(DealStage.LOST, lostAt, "Budget withdrawn");
    }

    @Test
    void staleAcceptanceForAnotherQuoteCannotOverwriteFrozenWin() {
        kafka.onQuoteAccepted(KAFKA_ACCEPTANCE);
        deliverRedis("""
                {"durationInMonths":12,"dealExternalId":"opp-7","quoteUuid":"quote-older","acceptedAt":"2025-11-01T22:00:00Z",
                 "totalAmount":999,"currency":"USD"}
                """);
        verify(metrics).record("redis", QuoteAcceptedOutcome.CLOSED);
        assertThat(claims).containsExactly("crm-quote-accepted/quote-7");
        assertThat(deal.getAcceptedQuoteId()).isEqualTo("quote-7");
        assertThat(deal.getWonAt()).isEqualTo(ACCEPTED);
        assertThat(deal.getCurrency()).isEqualTo("EUR");
        assertThat(deal.getAmount()).isEqualByComparingTo("100.04");
        assertThat(deal.getBaseAmount()).isEqualByComparingTo("112.55");
        assertSingleClosure(DealStage.WON, ACCEPTED, null);
    }

    @Test
    void redisAcceptanceWithoutEitherQuoteIdentifierCannotWin() {
        deliverRedis("""
                {"durationInMonths":12,"dealExternalId":"opp-7","quoteUuid":" ","quoteNumber":" "}
                """);
        assertThat(deal.getStage()).isEqualTo(DealStage.PROPOSAL);
        assertThat(deal.getWonAt()).isNull();
        verify(metrics).record("redis", QuoteAcceptedOutcome.INVALID_QUOTE);
        verifyNoInteractions(inbox);
        assertThat(claims).isEmpty();
        verify(deals, never()).save(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void softDeletedOpportunityCannotBeWonManuallyOrByAnAcceptance() {
        deal.setDeleted(true);
        assertThatThrownBy(() -> service.win(7L)).isInstanceOf(ResourceNotFoundException.class);
        kafka.onQuoteAccepted(KAFKA_ACCEPTANCE);
        verify(metrics).record("kafka", QuoteAcceptedOutcome.DEAL_NOT_FOUND);
        verifyNoInteractions(inbox);
        assertThat(deal.getStage()).isEqualTo(DealStage.PROPOSAL);
        assertThat(deal.getWonAt()).isNull();
        verify(deals, never()).save(any());
        verifyNoInteractions(outbox);
    }

    private void deliverRedis(String json) {
        Message message = mock(Message.class);
        when(message.getBody()).thenReturn(json.getBytes(StandardCharsets.UTF_8));
        redis.onMessage(message, null);
    }

    private void assertSingleClosure(DealStage terminal, Instant at, String reason) {
        verify(deals).save(deal);
        var stage = ArgumentCaptor.forClass(DealStageChangedEvent.class);
        var closed = ArgumentCaptor.forClass(DealClosedEvent.class);
        verify(outbox).publish(eq("Deal"), eq("opp-7"), eq(EventContractRegistry.DEAL_STAGE_CHANGED_V1), stage.capture());
        verify(outbox).publish(eq("Deal"), eq("opp-7"), eq(EventContractRegistry.DEAL_CLOSED_V1), closed.capture());
        verifyNoMoreInteractions(outbox);
        assertThat(stage.getValue().getFromStage()).isEqualTo("PROPOSAL");
        assertThat(stage.getValue().getToStage()).isEqualTo(terminal.name());
        assertThat(closed.getValue()).isEqualTo(new DealClosedEvent("opp-7", null, terminal.name(), "PROPOSAL", at, reason));
    }
}
