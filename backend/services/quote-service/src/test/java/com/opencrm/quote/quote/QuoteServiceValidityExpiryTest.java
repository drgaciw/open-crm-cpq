package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuoteExpiredEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.QuoteRampStepRepository;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.quote.ramp.RampScheduleValidator;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-451 / BC-05-05: SetValidity is enforced at accept, and ExpireQuote (manual and scheduled) moves a SENT quote to
 * EXPIRED and writes one {@code QuoteExpired} v1 outbox row through a single emission point.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DRG-451: quote validity, expiry and QuoteExpired")
class QuoteServiceValidityExpiryTest {

    /** 2026-12-05 in UTC. */
    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);
    private static final String STORED_TENANT = "tenant-stored";

    @Mock private QuoteRepository quoteRepository;
    @Mock private QuoteMapper quoteMapper;
    @Mock private QuoteNumberGenerator quoteNumberGenerator;
    @Mock private QuoteEventPublisher eventPublisher;
    @Mock private QuoteLineItemRepository quoteLineItemRepository;
    @Mock private PricingServiceClient pricingServiceClient;
    @Mock private ProductServiceClient productServiceClient;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private QuoteRampStepRepository quoteRampStepRepository;

    private QuoteService quoteService;

    @BeforeEach
    void setUp() {
        RampScheduleGuard guard = new RampScheduleGuard(quoteLineItemRepository, quoteRampStepRepository,
                new RampScheduleValidator(), new RampPricingProperties(), mock(ApprovalRoutingClient.class),
                mock(OutboxEventPublisher.class));
        quoteService = new QuoteService(quoteRepository, quoteMapper, quoteNumberGenerator, eventPublisher,
                quoteLineItemRepository, pricingServiceClient, productServiceClient, new ObjectMapper(),
                outboxEventPublisher, new CurrentActor("service:quote-service", false), guard);
        quoteService.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        when(quoteRepository.save(any(Quote.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @ParameterizedTest
    @EnumSource(value = QuoteStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "SENT")
    void onlySentMayBeAccepted(QuoteStatus status) {
        Quote quote = stored(1L, status, TODAY.plusDays(1));

        assertThatThrownBy(() -> quoteService.accept(1L))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("INVALID_STATUS_TRANSITION"));

        assertThat(quote.getStatus()).isEqualTo(status);
        assertThat(quote.getAcceptedAt()).isNull();
        verify(quoteRepository, never()).save(any());
        verifyNoInteractions(outboxEventPublisher, eventPublisher, quoteLineItemRepository);
    }

    // --- SetValidity: accept refuses a quote past its validity date (AC-1) ----------------------------------------

    @Test
    @DisplayName("accept refuses a SENT quote whose validUntil is in the past, with 409 QUOTE_VALIDITY_EXPIRED")
    void acceptRefusesQuotePastValidUntil() {
        Quote quote = stored(1L, QuoteStatus.SENT, TODAY.minusDays(1));

        assertThatThrownBy(() -> quoteService.accept(1L))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(error.getErrorCode()).isEqualTo("QUOTE_VALIDITY_EXPIRED");
                });

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.SENT);
        assertThat(quote.getAcceptedAt()).isNull();
        verify(quoteRepository, never()).save(any());
        verifyNoInteractions(outboxEventPublisher, eventPublisher);
    }

    @Test
    @DisplayName("accept is still allowed on the last valid day (validUntil is inclusive)")
    void acceptAllowedOnLastValidDay() {
        Quote quote = stored(2L, QuoteStatus.SENT, TODAY);
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(2L)).thenReturn(List.of());

        quoteService.accept(2L);

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.ACCEPTED);
    }

    @Test
    @DisplayName("a legacy quote without validUntil can still be accepted")
    void acceptAllowedWithoutValidUntil() {
        Quote quote = stored(3L, QuoteStatus.SENT, null);
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(3L)).thenReturn(List.of());

        quoteService.accept(3L);

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.ACCEPTED);
    }

    // --- ExpireQuote, manual: one QuoteExpired outbox row (AC-2) ---------------------------------------------------

    @Test
    @DisplayName("manual expire moves SENT to EXPIRED and writes exactly one QuoteExpired v1 outbox row")
    void manualExpireWritesOneQuoteExpiredRow() {
        Quote quote = stored(4L, QuoteStatus.SENT, TODAY.plusDays(10));

        quoteService.expire(4L);

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.EXPIRED);
        QuoteExpiredEvent event = capturePublished("Q-4");
        assertThat(event.getTrigger()).isEqualTo(QuoteExpiredEvent.TRIGGER_MANUAL);
        assertThat(event.getEventType()).isEqualTo("QuoteExpired");
        assertThat(event.getEventVersion()).isEqualTo(1);
        assertThat(event.getOccurredAt()).isEqualTo(NOW);
        assertThat(event.getQuoteId()).isEqualTo("4");
        assertThat(event.getQuoteUuid()).isEqualTo("uuid-4");
        assertThat(event.getQuoteNumber()).isEqualTo("Q-4");
        assertThat(event.getTenantId()).isEqualTo(STORED_TENANT);
        assertThat(event.getAccountId()).isEqualTo("CUST-1");
        assertThat(event.getDealExternalId()).isEqualTo("DEAL-1");
        assertThat(event.getPreviousStatus()).isEqualTo("SENT");
        assertThat(event.getValidUntil()).isEqualTo(TODAY.plusDays(10));
    }

    @ParameterizedTest
    @EnumSource(value = QuoteStatus.class, names = {"PENDING_APPROVAL", "IN_REVIEW", "APPROVED", "ACCEPTED", "EXPIRED"})
    @DisplayName("manual expire of a quote that is not SENT is refused and emits nothing (BC-04 routed quotes included)")
    void manualExpireOfNonSentQuoteEmitsNothing(QuoteStatus status) {
        Quote quote = stored(5L, status, TODAY.minusDays(3));

        assertThatThrownBy(() -> quoteService.expire(5L))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("INVALID_STATUS_TRANSITION"));

        assertThat(quote.getStatus()).isEqualTo(status);
        verifyNoInteractions(outboxEventPublisher);
    }

    // --- ExpireQuote, scheduled: the job's per-quote transition (AC-2, AC-3) --------------------------------------

    @Test
    @DisplayName("expireDue expires a SENT quote past validUntil and emits QuoteExpired with trigger SCHEDULED")
    void expireDueExpiresSentQuotePastValidity() {
        Quote quote = stored(6L, QuoteStatus.SENT, TODAY.minusDays(1));

        assertThat(quoteService.expireDue(6L, TODAY)).isTrue();

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.EXPIRED);
        QuoteExpiredEvent event = capturePublished("Q-6");
        assertThat(event.getTrigger()).isEqualTo(QuoteExpiredEvent.TRIGGER_SCHEDULED);
        assertThat(event.getTenantId()).as("the quote's stored tenant, never an ambient caller")
                .isEqualTo(STORED_TENANT);
    }

    @Test
    @DisplayName("expireDue is idempotent: an already EXPIRED quote is left alone and emits nothing")
    void expireDueIsIdempotent() {
        stored(7L, QuoteStatus.EXPIRED, TODAY.minusDays(1));

        assertThat(quoteService.expireDue(7L, TODAY)).isFalse();

        verify(quoteRepository, never()).save(any());
        verifyNoInteractions(outboxEventPublisher);
    }

    @Test
    @DisplayName("expireDue leaves a quote alone on its last valid day")
    void expireDueSkipsQuoteStillValid() {
        Quote quote = stored(8L, QuoteStatus.SENT, TODAY);

        assertThat(quoteService.expireDue(8L, TODAY)).isFalse();

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.SENT);
        verifyNoInteractions(outboxEventPublisher);
    }

    @ParameterizedTest
    @EnumSource(value = QuoteStatus.class, names = {"PENDING_APPROVAL", "IN_REVIEW", "APPROVED", "DRAFT"})
    @DisplayName("expireDue never expires a quote that is not SENT, including one waiting on a BC-04 approval")
    void expireDueSkipsQuotesThatAreNotSent(QuoteStatus status) {
        Quote quote = stored(9L, status, TODAY.minusDays(5));

        assertThat(quoteService.expireDue(9L, TODAY)).isFalse();

        assertThat(quote.getStatus()).isEqualTo(status);
        verifyNoInteractions(outboxEventPublisher);
    }

    @Test
    @DisplayName("expireDue of a missing or deleted quote is a no-op")
    void expireDueOfMissingQuoteIsNoOp() {
        when(quoteRepository.findByIdAndDeletedFalse(10L)).thenReturn(Optional.empty());

        assertThat(quoteService.expireDue(10L, TODAY)).isFalse();

        verifyNoInteractions(outboxEventPublisher);
    }

    @Test
    @DisplayName("the event id is stable per quote and is both the envelope id and the payload eventId")
    void eventIdIsStableAndSharedWithEnvelope() {
        stored(11L, QuoteStatus.SENT, TODAY.minusDays(1));

        quoteService.expireDue(11L, TODAY);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<UUID> envelopeId = ArgumentCaptor.forClass(UUID.class);
        verify(outboxEventPublisher).publish(eq("Quote"), eq("Q-11"), any(EventContract.class), payload.capture(),
                envelopeId.capture());
        UUID expected = QuoteService.expiredEventIdFor("uuid-11");
        assertThat(envelopeId.getValue()).isEqualTo(expected);
        assertThat(((QuoteExpiredEvent) payload.getValue()).getEventId()).isEqualTo(expected.toString());
        assertThat(QuoteService.expiredEventIdFor("uuid-11")).isEqualTo(expected);
        assertThat(QuoteService.expiredEventIdFor("uuid-12")).isNotEqualTo(expected);
    }

    private QuoteExpiredEvent capturePublished(String quoteNumber) {
        ArgumentCaptor<EventContract> contract = ArgumentCaptor.forClass(EventContract.class);
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outboxEventPublisher).publish(eq("Quote"), eq(quoteNumber), contract.capture(), payload.capture(),
                any(UUID.class));
        verify(outboxEventPublisher, never()).publish(anyString(), anyString(), any(EventContract.class), any());
        assertThat(contract.getValue().topic()).isEqualTo("cpq.quote.expired");
        assertThat(contract.getValue().eventType()).isEqualTo("QuoteExpired");
        assertThat(contract.getValue().eventVersion()).isEqualTo(1);
        assertThat(contract.getValue().owner()).isEqualTo("quote-service");
        assertThat(payload.getValue()).isInstanceOf(QuoteExpiredEvent.class);
        return (QuoteExpiredEvent) payload.getValue();
    }

    private Quote stored(long id, QuoteStatus status, LocalDate validUntil) {
        Quote quote = Quote.builder()
                .uuid("uuid-" + id)
                .quoteNumber("Q-" + id)
                .name("Quote " + id)
                .customerExternalId("CUST-1")
                .dealExternalId("DEAL-1")
                .tenantId(STORED_TENANT)
                .status(status)
                .currency("USD")
                .validUntil(validUntil)
                .subtotal(BigDecimal.ZERO)
                .totalAmount(BigDecimal.ZERO)
                .lineItems(new ArrayList<>())
                .build();
        quote.setId(id);
        when(quoteRepository.findByIdAndDeletedFalse(id)).thenReturn(Optional.of(quote));
        return quote;
    }
}
