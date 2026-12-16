package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.approval.ApprovalMatrixBff;
import com.opencrm.quote.approval.ApprovalRequestRepository;
import com.opencrm.quote.approval.ApprovalService;
import com.opencrm.quote.approval.ApprovalSubmitRequest;
import com.opencrm.quote.approval.MatrixApprovalSubmitRequest;
import com.opencrm.quote.approval.QuotePolicyEvaluation;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.client.PricingLineResultView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.LineItemCreateRequest;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.lineitem.QuoteLineItemService;
import com.opencrm.quote.lineitem.QuoteTermExtensionAuditWriter;
import com.opencrm.quote.ramp.QuoteRampStep;
import com.opencrm.quote.ramp.QuoteRampStepRepository;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampPriceBasis;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampReasons;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleException;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.quote.ramp.RampScheduleValidator;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-996: verifies general {@code priceStale} lifecycle across flat and ramp quotes.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-996: general priceStale flag and stale-price guard across all quotes")
class QuotePriceStaleTest {

    private static final String TENANT = "11111111-1111-4111-8111-111111111111";

    @Mock
    private QuoteRepository quoteRepository;
    @Mock
    private QuoteNumberGenerator quoteNumberGenerator;
    @Mock
    private QuoteEventPublisher eventPublisher;
    @Mock
    private QuoteLineItemRepository quoteLineItemRepository;
    @Mock
    private PricingServiceClient pricingServiceClient;
    @Mock
    private ProductServiceClient productServiceClient;
    @Mock
    private OutboxEventPublisher outboxEventPublisher;
    @Mock
    private QuoteRampStepRepository quoteRampStepRepository;
    @Mock
    private ApprovalRoutingClient approvalRoutingClient;
    @Mock
    private ApprovalRequestRepository approvalRequestRepository;
    @Mock
    private QuoteTermExtensionAuditWriter termExtensionAuditWriter;
    @Mock
    private EntityManager entityManager;

    private QuoteMapper quoteMapper;
    private RampScheduleGuard rampScheduleGuard;
    private QuoteService quoteService;
    private QuoteLineItemService lineItemService;
    private ApprovalService approvalService;
    private ApprovalMatrixBff approvalMatrixBff;

    @BeforeEach
    void setUp() {
        quoteMapper = Mappers.getMapper(QuoteMapper.class);
        RampPricingProperties rampProperties = new RampPricingProperties();
        RampScheduleValidator validator = new RampScheduleValidator();
        rampScheduleGuard = new RampScheduleGuard(
                quoteLineItemRepository,
                quoteRampStepRepository,
                validator,
                rampProperties,
                approvalRoutingClient,
                outboxEventPublisher);
        quoteService = new QuoteService(
                quoteRepository,
                quoteMapper,
                quoteNumberGenerator,
                eventPublisher,
                quoteLineItemRepository,
                pricingServiceClient,
                productServiceClient,
                new ObjectMapper(),
                outboxEventPublisher,
                new CurrentActor("service:quote-service", false),
                rampScheduleGuard);
        RampScheduleAttacher attacher = new RampScheduleAttacher(
                rampProperties, validator, new RampEscalatorExpander());
        lineItemService = new QuoteLineItemService(
                quoteLineItemRepository,
                quoteRepository,
                attacher,
                rampScheduleGuard,
                termExtensionAuditWriter,
                outboxEventPublisher);
        ReflectionTestUtils.setField(lineItemService, "entityManager", entityManager);
        approvalService = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRequestRepository,
                quoteRepository,
                approvalRoutingClient,
                false,
                rampScheduleGuard,
                QuotePolicyEvaluation.notConfigured());
        approvalMatrixBff = new ApprovalMatrixBff(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                quoteRepository,
                approvalRoutingClient,
                QuotePolicyEvaluation.notConfigured());
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("adding, updating, or removing a line on a flat quote sets priceStale=true while keeping rampScheduleStale=false")
    void lineMutationsOnFlatQuoteMarkPriceStale() {
        Quote quote = flatQuote(QuoteStatus.DRAFT, false);
        QuoteLineItem existing = flatLine(quote, 10L, 2, new BigDecimal("100.00"));
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quoteLineItemRepository.findMaxLineNumberIncludingRemoved(1L)).thenReturn(0);
        when(quoteLineItemRepository.save(any(QuoteLineItem.class))).thenAnswer(inv -> {
            QuoteLineItem item = inv.getArgument(0);
            if (item.getId() == null) item.setId(10L);
            return item;
        });
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(existing));
        when(quoteLineItemRepository.findByIdAndDeletedFalse(10L)).thenReturn(Optional.of(existing));

        // 1. Add line
        lineItemService.addLineItem(1L, LineItemCreateRequest.builder()
                .productExternalId("101").productName("Seats").quantity(2).listPrice(new BigDecimal("100.00")).build());
        assertThat(quote.isPriceStale()).isTrue();
        assertThat(quote.isRampScheduleStale()).isFalse();
        assertThat(quoteMapper.toDto(quote).isPriceStale()).isTrue();

        // 2. Update line after clearing priceStale
        quote.setPriceStale(false);
        lineItemService.updateLineItem(1L, 10L, LineItemCreateRequest.builder()
                .productExternalId("101").productName("Seats").quantity(5).listPrice(new BigDecimal("100.00")).build());
        assertThat(quote.isPriceStale()).isTrue();
        assertThat(quote.isRampScheduleStale()).isFalse();

        // 3. Remove line after clearing priceStale
        quote.setPriceStale(false);
        lineItemService.removeLineItem(1L, 10L);
        assertThat(quote.isPriceStale()).isTrue();
        assertThat(quote.isRampScheduleStale()).isFalse();
    }

    @Test
    @DisplayName("pricing-affecting quote header edits mark priceStale=true, while metadata-only edits leave priceStale=false")
    void pricingHeaderEditMarksPriceStaleMetadataDoesNot() {
        Quote quote = flatQuote(QuoteStatus.DRAFT, false);
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of());

        QuoteDto metadataOnly = quoteService.update(1L, QuoteUpdateRequest.builder()
                .name("Renamed Quote").notes("Just notes").build());
        assertThat(metadataOnly.isPriceStale()).isFalse();

        QuoteDto currencyChanged = quoteService.update(1L, QuoteUpdateRequest.builder()
                .currency("EUR").build());
        assertThat(currencyChanged.isPriceStale()).isTrue();
        assertThat(currencyChanged.isRampScheduleStale()).isFalse();
    }

    @Test
    @DisplayName("submitForReview, submitForApproval, matrix submit, send, and accept refuse a flat quote with priceStale=true (409 STALE_PRICE)")
    void flatQuoteWithPriceStaleRefusedAcrossAllForwardTransitions() {
        Quote draft = flatQuote(QuoteStatus.DRAFT, true);
        QuoteLineItem line = flatLine(draft, 10L, 2, new BigDecimal("100.00"));
        draft.getLineItems().add(line);
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(draft));

        assertStalePrice(() -> quoteService.submitForReview(1L));
        assertStalePrice(() -> approvalService.submitForApproval(
                1L, ApprovalSubmitRequest.builder().expectedVersion(0L).build()));

        // Matrix BFF also fails closed with 409 STALE_PRICE
        TestCallers.signInUserInTenant("seller-1", TENANT, null, "CPQ.User");
        when(quoteRepository.findByIdAndTenantIdAndDeletedFalse(1L, TENANT)).thenReturn(Optional.of(draft));
        assertStalePrice(() -> approvalMatrixBff.submitForApproval(
                1L, MatrixApprovalSubmitRequest.builder().build()));
        TestCallers.clear();

        // send & accept
        draft.setStatus(QuoteStatus.APPROVED);
        assertStalePrice(() -> quoteService.send(1L));

        draft.setStatus(QuoteStatus.SENT);
        assertStalePrice(() -> quoteService.accept(1L));

        verify(quoteRepository, never()).save(any());
        verify(approvalRoutingClient, never()).submit(any());
        verify(approvalRoutingClient, never()).submitMatrix(any());
    }

    @Test
    @DisplayName("calculate() clears priceStale=false so submitForReview, submitForApproval, send, and accept succeed")
    void calculateClearsPriceStaleAndAllowsLifecycleTransitions() {
        Quote quote = flatQuote(QuoteStatus.DRAFT, true);
        quote.setApprovalTier("DEAL_DESK");
        QuoteLineItem line = flatLine(quote, 10L, 2, new BigDecimal("100.00"));
        quote.getLineItems().add(line);

        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(line));
        when(quoteLineItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(pricingServiceClient.executePricing(anyMap())).thenReturn(ApiResponse.success(PricingExecuteView.builder()
                .success(true)
                .approvalTier("DEAL_DESK")
                .lineResults(List.of(PricingLineResultView.builder()
                        .productExternalId("101")
                        .quantity(2)
                        .listPrice(new BigDecimal("100.00"))
                        .unitPrice(new BigDecimal("100.00"))
                        .finalPrice(new BigDecimal("200.00"))
                        .discountAmount(BigDecimal.ZERO)
                        .build()))
                .build()));

        QuoteDto calculated = quoteService.calculate(1L);
        assertThat(calculated.isPriceStale()).isFalse();
        assertThat(quote.isPriceStale()).isFalse();
        assertThat(quote.isRampScheduleStale()).isFalse();

        // submitForReview now succeeds
        when(productServiceClient.validateConfiguration(anyList())).thenReturn(
                ConfigurationValidationResult.builder().valid(true).build());
        QuoteDto inReview = quoteService.submitForReview(1L);
        assertThat(inReview.getStatus()).isEqualTo(QuoteStatus.IN_REVIEW);

        // submitForApproval now succeeds
        RoutingApprovalDto pending = RoutingApprovalDto.builder()
                .id(55L).quoteId("1").status("PENDING").approvalTier("DEAL_DESK")
                .submittedAt(Instant.parse("2026-12-11T12:00:00Z")).build();
        when(approvalRoutingClient.submit(any())).thenReturn(pending);
        when(approvalRoutingClient.getById(55L)).thenReturn(pending);
        assertThat(approvalService.submitForApproval(
                1L, ApprovalSubmitRequest.builder().expectedVersion(0L).build()).getId()).isEqualTo(55L);

        // send & accept now succeed
        quote.setStatus(QuoteStatus.APPROVED);
        assertThat(quoteService.send(1L).getStatus()).isEqualTo(QuoteStatus.SENT);
        assertThat(quoteService.accept(1L).getStatus()).isEqualTo(QuoteStatus.ACCEPTED);
    }

    @Test
    @DisplayName("ramp quote with rampScheduleStale=true continues returning RAMP_SCHEDULE_STALE (no regression)")
    void rampQuoteWithRampScheduleStaleKeepsRampScheduleStaleError() {
        Quote rampQuote = flatQuote(QuoteStatus.DRAFT, true);
        rampQuote.setRampScheduleStale(true);
        QuoteLineItem rampLine = flatLine(rampQuote, 10L, 1, new BigDecimal("100.00"));
        rampLine.setLineItemType("SUBSCRIPTION");
        rampLine.setBillingFrequency("MONTHLY");
        rampLine.getRampSteps().add(QuoteRampStep.builder()
                .lineItem(rampLine)
                .sequence(1)
                .startMonth(1)
                .months(12)
                .quantity(1)
                .priceBasis(RampPriceBasis.ABSOLUTE.name())
                .unitPrice(new BigDecimal("100.0000"))
                .build());
        rampQuote.getLineItems().add(rampLine);

        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(rampQuote));
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(rampLine));

        assertThatThrownBy(() -> quoteService.submitForReview(1L))
                .isInstanceOfSatisfying(RampScheduleException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(RampReasons.SCHEDULE_STALE);
                });
    }

    private static void assertStalePrice(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("STALE_PRICE");
                    assertThat(ex.getMessage()).isEqualTo("Quote pricing is stale; recalculate before continuing");
                });
    }

    private static Quote flatQuote(QuoteStatus status, boolean priceStale) {
        Quote quote = Quote.builder()
                .quoteNumber("Q-996")
                .name("Flat Quote")
                .customerExternalId("acct-1")
                .tenantId(TENANT)
                .status(status)
                .currency("USD")
                .durationInMonths(12)
                .priceStale(priceStale)
                .rampScheduleStale(false)
                .build();
        quote.setId(1L);
        quote.setUuid("quote-uuid-996");
        quote.setVersion(0L);
        return quote;
    }

    private static QuoteLineItem flatLine(Quote quote, Long id, int qty, BigDecimal price) {
        QuoteLineItem line = QuoteLineItem.builder()
                .quote(quote)
                .productExternalId("101")
                .productName("Seats")
                .quantity(qty)
                .listPrice(price)
                .unitPrice(price)
                .netPrice(price)
                .extendedAmount(price.multiply(BigDecimal.valueOf(qty)))
                .build();
        line.setId(id);
        line.setUuid("line-uuid-" + id);
        return line;
    }
}
