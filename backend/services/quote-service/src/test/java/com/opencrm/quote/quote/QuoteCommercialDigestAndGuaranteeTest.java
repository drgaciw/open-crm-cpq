package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.client.PricingLineResultView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.LineItemCreateRequest;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.lineitem.QuoteLineItemService;
import com.opencrm.quote.lineitem.QuoteTermExtensionAuditWriter;
import com.opencrm.quote.ramp.QuoteRampStepRepository;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.quote.ramp.RampScheduleValidator;
import com.opencrm.security.CurrentActor;
import jakarta.persistence.EntityManager;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.when;

/**
 * DRG-996 (A3 + A7): TDD verification covering T07, T08, and T17.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-996 A3+A7: commercial dependency digest staleness, approval invalidation, and price guarantee date")
class QuoteCommercialDigestAndGuaranteeTest {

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
    private QuoteTermExtensionAuditWriter termExtensionAuditWriter;
    @Mock
    private EntityManager entityManager;

    private QuoteMapper quoteMapper;
    private QuoteService quoteService;
    private QuoteLineItemService lineItemService;

    @BeforeEach
    void setUp() {
        quoteMapper = Mappers.getMapper(QuoteMapper.class);
        RampPricingProperties rampProperties = new RampPricingProperties();
        RampScheduleValidator validator = new RampScheduleValidator();
        RampScheduleGuard rampScheduleGuard = new RampScheduleGuard(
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
    }

    @Test
    @DisplayName("T07: changing unit price ($80 -> $79) or policy revision changes commercialDependencyDigest, marks priceStale, and invalidates prior APPROVED state")
    void t07DigestChangeInvalidatesPriceAndPriorApproval() {
        Quote quote = baseQuote(QuoteStatus.DRAFT);
        QuoteLineItem line = lineItem(quote, 10L, "101", 10, new BigDecimal("80.00"));
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(any(Quote.class))).thenAnswer(inv -> inv.getArgument(0));
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(line));
        when(quoteLineItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(pricingServiceClient.executePricing(anyMap()))
                .thenReturn(pricingResponse("101", "80.00", "800.00", "policy-v1", "pb-v1"));

        // 1. Initial calculate binds SHA-256 commercial_dependency_digest at $80
        QuoteDto initial = quoteService.calculate(1L);
        String digestAt80 = initial.getCommercialDependencyDigest();
        assertThat(digestAt80).isNotNull().matches("^[0-9a-f]{64}$");
        assertThat(initial.isPriceStale()).isFalse();

        // Simulate quote approved at $80
        quote.setStatus(QuoteStatus.APPROVED);
        quote.setApprovalState(ApprovalState.APPROVED);
        quote.setApprovalSubmissionId(99L);
        quote.setApprovalSubmissionVersion(2L);

        // 2. Price shifts $80 -> $79 on recalculation -> digest changes -> prior APPROVED state invalidated!
        when(pricingServiceClient.executePricing(anyMap()))
                .thenReturn(pricingResponse("101", "79.00", "790.00", "policy-v1", "pb-v1"));
        QuoteDto recalculatedAt79 = quoteService.calculate(1L);
        assertThat(recalculatedAt79.getCommercialDependencyDigest())
                .isNotNull()
                .isNotEqualTo(digestAt80);
        assertThat(recalculatedAt79.getApprovalState()).isEqualTo(ApprovalState.NONE);
        assertThat(recalculatedAt79.getStatus()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(quote.getApprovalSubmissionId()).isNull();
        assertThat(quote.getApprovalSubmissionVersion()).isNull();

        // 3. Re-approve at $79, then edit line price $79 -> $78 in DRAFT -> priceStale=true and approval invalidated
        quote.setApprovalState(ApprovalState.APPROVED);
        when(quoteLineItemRepository.findByIdAndDeletedFalse(10L)).thenReturn(Optional.of(line));
        when(quoteLineItemRepository.save(any(QuoteLineItem.class))).thenAnswer(inv -> inv.getArgument(0));
        lineItemService.updateLineItem(1L, 10L, LineItemCreateRequest.builder()
                .productExternalId("101")
                .productName("Seats")
                .lineItemType("SAAS_SEAT_NAMED")
                .quantity(10)
                .listPrice(new BigDecimal("78.00"))
                .billingFrequency("MONTHLY")
                .build());
        assertThat(quote.isPriceStale()).isTrue();
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.NONE);

        // 4. Policy version change alone (same $78 price, policy-v1 -> policy-v2) changes digest and invalidates approval
        when(pricingServiceClient.executePricing(anyMap()))
                .thenReturn(pricingResponse("101", "78.00", "780.00", "policy-v1", "pb-v1"));
        QuoteDto atPolicyV1 = quoteService.calculate(1L);
        quote.setStatus(QuoteStatus.APPROVED);
        quote.setApprovalState(ApprovalState.APPROVED);

        when(pricingServiceClient.executePricing(anyMap()))
                .thenReturn(pricingResponse("101", "78.00", "780.00", "policy-v2", "pb-v1"));
        QuoteDto atPolicyV2 = quoteService.calculate(1L);
        assertThat(atPolicyV2.getCommercialDependencyDigest()).isNotEqualTo(atPolicyV1.getCommercialDependencyDigest());
        assertThat(atPolicyV2.getApprovalState()).isEqualTo(ApprovalState.NONE);
        assertThat(atPolicyV2.getStatus()).isEqualTo(QuoteStatus.DRAFT);
    }

    @Test
    @DisplayName("T08: repeating an identical save or calculate with unchanged digest preserves priceStale=false and APPROVED state")
    void t08IdenticalSaveAndRecalculatePreserveApprovalState() {
        Quote quote = baseQuote(QuoteStatus.DRAFT);
        QuoteLineItem line = lineItem(quote, 10L, "101", 10, new BigDecimal("80.00"));
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(any(Quote.class))).thenAnswer(inv -> inv.getArgument(0));
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(line));
        when(quoteLineItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(pricingServiceClient.executePricing(anyMap()))
                .thenReturn(pricingResponse("101", "80.00", "800.00", "policy-v1", "pb-v1"));

        QuoteDto first = quoteService.calculate(1L);
        String digest = first.getCommercialDependencyDigest();
        quote.setStatus(QuoteStatus.APPROVED);
        quote.setApprovalState(ApprovalState.APPROVED);

        // Identical repeat calculate with exact same inputs & policy version preserves APPROVED
        QuoteDto repeatCalc = quoteService.calculate(1L);
        assertThat(repeatCalc.getCommercialDependencyDigest()).isEqualTo(digest);
        assertThat(repeatCalc.isPriceStale()).isFalse();
        assertThat(repeatCalc.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
        assertThat(repeatCalc.getStatus()).isEqualTo(QuoteStatus.APPROVED);

        // Identical header save in DRAFT (metadata/notes only) preserves priceStale=false and APPROVED
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setApprovalState(ApprovalState.APPROVED);
        QuoteDto metadataUpdate = quoteService.update(1L, QuoteUpdateRequest.builder()
                .name("Renamed Offer")
                .notes("Formatting tweak")
                .validUntil(LocalDate.of(2026, 8, 31))
                .build());
        assertThat(metadataUpdate.isPriceStale()).isFalse();
        assertThat(metadataUpdate.getApprovalState()).isEqualTo(ApprovalState.APPROVED);

        // Identical line save (same commercial inputs, notes tweak only) preserves priceStale=false and APPROVED
        when(quoteLineItemRepository.findByIdAndDeletedFalse(10L)).thenReturn(Optional.of(line));
        when(quoteLineItemRepository.save(any(QuoteLineItem.class))).thenAnswer(inv -> inv.getArgument(0));
        lineItemService.updateLineItem(1L, 10L, LineItemCreateRequest.builder()
                .productExternalId("101")
                .productName("Seats (Renamed)")
                .lineItemType("SAAS_SEAT_NAMED")
                .quantity(10)
                .listPrice(new BigDecimal("80.00"))
                .billingFrequency("MONTHLY")
                .notes("Internal note")
                .build());
        assertThat(quote.isPriceStale()).isFalse();
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    @DisplayName("T17: June offer guaranteed through July 15 stays $80 through July 15, expires July 16 (PRICE_GUARANTEE_EXPIRED), accepted replays $80, open draft invalidates immediately")
    void t17PriceGuaranteeDateDistinctFromValidUntilAcrossSentAcceptedAndDraft() {
        LocalDate validUntil = LocalDate.of(2026, 7, 31);
        LocalDate priceGuaranteeEnd = LocalDate.of(2026, 7, 15);

        Quote sentOffer = baseQuote(QuoteStatus.SENT);
        sentOffer.setValidUntil(validUntil);
        sentOffer.setPriceGuaranteeEndDate(priceGuaranteeEnd);
        sentOffer.setApprovalState(ApprovalState.APPROVED);
        sentOffer.setPriceStale(false);
        QuoteLineItem sentLine = lineItem(sentOffer, 10L, "101", 10, new BigDecimal("80.00"));
        sentOffer.setTotalAmount(new BigDecimal("800.00"));
        String juneDigestAt80 = CommercialDependencyDigest.compute(sentOffer, List.of(sentLine), "ag-1", "pb-june-80", "pol-1");
        sentOffer.setCommercialDependencyDigest(juneDigestAt80);
        String julyCatalogDigestAt85 = CommercialDependencyDigest.compute(
                sentOffer, List.of(lineItem(sentOffer, 10L, "101", 10, new BigDecimal("85.00"))), "ag-1", "pb-july-85", "pol-1");

        assertThat(sentOffer.getPriceGuaranteeEndDate()).isNotEqualTo(sentOffer.getValidUntil());
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(sentOffer));
        when(quoteRepository.save(any(Quote.class))).thenAnswer(inv -> inv.getArgument(0));
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(sentLine));

        // 1. July 1 & July 15 (asOf <= priceGuaranteeEndDate): stays pinned at $80 despite July 1 catalog drift ($85)
        QuotePriceGuaranteePolicy.Evaluation july1 = quoteService.evaluatePriceGuarantee(
                1L, LocalDate.of(2026, 7, 1), julyCatalogDigestAt85);
        assertThat(july1.outcome()).isEqualTo(QuotePriceGuaranteePolicy.Outcome.GUARANTEED_PINNED);
        assertThat(july1.priceStale()).isFalse();
        assertThat(sentOffer.isPriceStale()).isFalse();

        QuotePriceGuaranteePolicy.Evaluation july15 = quoteService.evaluatePriceGuarantee(
                1L, LocalDate.of(2026, 7, 15), julyCatalogDigestAt85);
        assertThat(july15.outcome()).isEqualTo(QuotePriceGuaranteePolicy.Outcome.GUARANTEED_PINNED);
        assertThat(sentOffer.isPriceStale()).isFalse();
        assertThat(sentLine.getUnitPrice()).isEqualByComparingTo("80.00");

        // 2. July 16 (asOf > priceGuaranteeEndDate, even while validUntil=July 31 is still future!):
        //    requires fresh revision/recalculation -> priceStale=true and accept() fails with 409 PRICE_GUARANTEE_EXPIRED
        quoteService.setClock(Clock.fixed(Instant.parse("2026-07-16T12:00:00Z"), ZoneOffset.UTC));
        assertThatThrownBy(() -> quoteService.accept(1L))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICE_GUARANTEE_EXPIRED");
                });

        QuotePriceGuaranteePolicy.Evaluation july16 = quoteService.evaluatePriceGuarantee(
                1L, LocalDate.of(2026, 7, 16), julyCatalogDigestAt85);
        assertThat(july16.outcome()).isEqualTo(QuotePriceGuaranteePolicy.Outcome.GUARANTEE_EXPIRED);
        assertThat(july16.errorCode()).isEqualTo("PRICE_GUARANTEE_EXPIRED");
        assertThat(sentOffer.isPriceStale()).isTrue();
        assertThat(sentOffer.getApprovalState()).isEqualTo(ApprovalState.NONE);

        // 3. Acceptance on July 15 (within guarantee) succeeds at $80, and ACCEPTED quote replays $80 on July 16+
        sentOffer.setPriceStale(false);
        sentOffer.setApprovalState(ApprovalState.APPROVED);
        quoteService.setClock(Clock.fixed(Instant.parse("2026-07-15T23:59:00Z"), ZoneOffset.UTC));
        QuoteDto accepted = quoteService.accept(1L);
        assertThat(accepted.getStatus()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(accepted.getTotalAmount()).isEqualByComparingTo("800.00");

        QuotePriceGuaranteePolicy.Evaluation acceptedReplayJuly20 = quoteService.evaluatePriceGuarantee(
                1L, LocalDate.of(2026, 7, 20), julyCatalogDigestAt85);
        assertThat(acceptedReplayJuly20.outcome()).isEqualTo(QuotePriceGuaranteePolicy.Outcome.ACCEPTED_IMMUTABLE);
        assertThat(acceptedReplayJuly20.priceStale()).isFalse();
        assertThat(sentOffer.isPriceStale()).isFalse();
        assertThat(sentLine.getUnitPrice()).isEqualByComparingTo("80.00");

        // 4. Open DRAFT quote with future priceGuaranteeEndDate invalidates IMMEDIATELY on July 1 input drift
        Quote openDraft = baseQuote(QuoteStatus.DRAFT);
        openDraft.setId(2L);
        openDraft.setValidUntil(validUntil);
        openDraft.setPriceGuaranteeEndDate(priceGuaranteeEnd);
        openDraft.setCommercialDependencyDigest(juneDigestAt80);
        openDraft.setApprovalState(ApprovalState.APPROVED);
        when(quoteRepository.findByIdAndDeletedFalse(2L)).thenReturn(Optional.of(openDraft));

        QuotePriceGuaranteePolicy.Evaluation draftDrift = quoteService.evaluatePriceGuarantee(
                2L, LocalDate.of(2026, 7, 1), julyCatalogDigestAt85);
        assertThat(draftDrift.outcome()).isEqualTo(QuotePriceGuaranteePolicy.Outcome.DRIFT_INVALIDATED);
        assertThat(draftDrift.errorCode()).isEqualTo("STALE_PRICE");
        assertThat(openDraft.isPriceStale()).isTrue();
        assertThat(openDraft.getApprovalState()).isEqualTo(ApprovalState.NONE);
    }

    @Test
    @DisplayName("QuoteMapper maps priceGuaranteeEndDate on create/update/dto and never accepts commercialDependencyDigest from client")
    void mapperExposesPriceGuaranteeAndProtectsDigest() {
        QuoteCreateRequest createRequest = QuoteCreateRequest.builder()
                .name("June Offer")
                .customerExternalId("cust-1")
                .validUntil(LocalDate.of(2026, 7, 31))
                .priceGuaranteeEndDate(LocalDate.of(2026, 7, 15))
                .build();
        Quote entity = quoteMapper.toEntity(createRequest);
        assertThat(entity.getPriceGuaranteeEndDate()).isEqualTo(LocalDate.of(2026, 7, 15));
        assertThat(entity.getValidUntil()).isEqualTo(LocalDate.of(2026, 7, 31));
        assertThat(entity.getCommercialDependencyDigest()).isNull();

        entity.setCommercialDependencyDigest("b".repeat(64));
        quoteMapper.updateEntity(QuoteUpdateRequest.builder()
                .priceGuaranteeEndDate(LocalDate.of(2026, 7, 20))
                .build(), entity);
        assertThat(entity.getPriceGuaranteeEndDate()).isEqualTo(LocalDate.of(2026, 7, 20));
        assertThat(entity.getCommercialDependencyDigest()).isEqualTo("b".repeat(64));

        QuoteDto dto = quoteMapper.toDto(entity);
        assertThat(dto.getPriceGuaranteeEndDate()).isEqualTo(LocalDate.of(2026, 7, 20));
        assertThat(dto.getCommercialDependencyDigest()).isEqualTo("b".repeat(64));
    }

    private static Quote baseQuote(QuoteStatus status) {
        Quote quote = Quote.builder()
                .quoteNumber("Q-DRG996-1")
                .name("Enterprise Offer")
                .customerExternalId("cust-1")
                .tenantId("tenant-1")
                .status(status)
                .dealType(DealType.NEW)
                .currency("USD")
                .region("US")
                .durationInMonths(12)
                .priceStale(false)
                .approvalState(ApprovalState.NONE)
                .build();
        quote.setId(1L);
        quote.setUuid("uuid-drg996-1");
        quote.setVersion(1L);
        return quote;
    }

    private static QuoteLineItem lineItem(Quote quote, Long id, String productId, int qty, BigDecimal unitPrice) {
        QuoteLineItem item = QuoteLineItem.builder()
                .quote(quote)
                .productExternalId(productId)
                .productName("Seats")
                .lineItemType("SAAS_SEAT_NAMED")
                .quantity(qty)
                .listPrice(unitPrice)
                .unitPrice(unitPrice)
                .netPrice(unitPrice)
                .extendedAmount(unitPrice.multiply(BigDecimal.valueOf(qty)))
                .billingFrequency("MONTHLY")
                .sortOrder(0)
                .lineNumber(1)
                .build();
        item.setId(id);
        item.setUuid("line-uuid-" + id);
        return item;
    }

    private static ApiResponse<PricingExecuteView> pricingResponse(
            String productId, String unitPrice, String finalPrice, String policyVersion, String priceBookVersion) {
        PricingLineResultView lineResult = PricingLineResultView.builder()
                .productExternalId(productId)
                .lineItemType("SAAS_SEAT_NAMED")
                .listPrice(new BigDecimal(unitPrice))
                .unitPrice(new BigDecimal(unitPrice))
                .discountAmount(BigDecimal.ZERO)
                .finalPrice(new BigDecimal(finalPrice))
                .build();
        com.fasterxml.jackson.databind.node.ObjectNode waterfall = new ObjectMapper().createObjectNode();
        waterfall.put("policyVersion", policyVersion);
        waterfall.put("priceBookVersion", priceBookVersion);
        waterfall.put("agreementVersion", "ag-v1");
        PricingExecuteView view = PricingExecuteView.builder()
                .success(true)
                .lineResults(List.of(lineResult))
                .waterfall(waterfall)
                .build();
        return ApiResponse.success(view);
    }
}
