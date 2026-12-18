package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.quote.client.*;
import com.opencrm.quote.lineitem.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class QuotePoolPricingTest {
    private static final LocalDate JAN = LocalDate.of(2026, 1, 1);
    private static final String HASH = "a".repeat(64);
    private final QuoteRepository quotes = mock(QuoteRepository.class);
    private final PoolBundleCatalog catalog = mock(PoolBundleCatalog.class);
    private final PoolPricingClient client = mock(PoolPricingClient.class);
    private static final String URL = "http://routing.test/api/v1/approvals/internal/pool-evaluation";
    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://routing.test");
    private final MockRestServiceServer routing = MockRestServiceServer.bindTo(builder).build();
    private final QuotePoolPricing service = new QuotePoolPricing(quotes, catalog, client, builder.build());
    private final Quote quote = Quote.builder().id(2L).tenantId("A").quoteNumber("Q2").customerExternalId("AC")
            .region("NA").currency("USD").startDate(JAN).durationInMonths(12).poolVersion("v1").build();
    private final QuoteLineItem line = item(1L, "A");

    @BeforeEach void setup() {
        caller("A", "AC");
        quote.getLineItems().add(line);
        when(quotes.findByQuoteNumberAndTenantIdAndDeletedFalse("Q2", "A")).thenReturn(Optional.of(quote));
        when(catalog.contains("A", "bundle", "A")).thenReturn(true);
        when(client.price(any())).thenAnswer(_ -> result(HASH));
        routing.expect(manyTimes(), requestTo(URL)).andRespond(withSuccess("""
                {"success":true,"data":{"verdict":"PASS","requiredTiers":[]}}
                """, MediaType.APPLICATION_JSON));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void caller(String tid, String account) {
        var token = Jwt.withTokenValue("fixture").header("alg", "none").subject("seller")
                .claim("tid", tid).claim("account_id", account).claim("scp", "user").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token, List.of()));
    }

    private QuoteLineItem item(Long id, String sku) {
        return QuoteLineItem.builder().id(id).quote(quote).productExternalId(sku).quantity(60).unitOfMeasure("SEAT")
                .poolBundleId("bundle").groupName("Group 1").serviceStart(JAN).serviceEndExclusive(JAN.plusMonths(2))
                .unitPrice(BigDecimal.ONE).listPrice(BigDecimal.ONE).build();
    }

    private PricingExecuteView result(String hash) {
        var row = PricingLineResultView.builder().productExternalId("A").quantity(60).listPrice(BigDecimal.TEN)
                .unitPrice(new BigDecimal("9")).discountRate(new BigDecimal(".1")).discountAmount(new BigDecimal("60"))
                .finalPrice(new BigDecimal("540")).pool(new ObjectMapper().valueToTree(Map.of("lineId", "1", "inputHash", hash, "reasons", List.of("NO_CONTRACT")))).build();
        return PricingExecuteView.builder().success(true).approvalState("APPROVED").lineResults(List.of(row)).build();
    }

    @Test void onlyStoredLinesAndTermsTravelToPricing() {
        service.calculate(quote, List.of(line));
        var body = ArgumentCaptor.forClass(PooledQuote.class);
        verify(client).price(body.capture());
        var sent = body.getValue();
        assertThat(sent.tenantId()).isEqualTo("A");
        assertThat(sent.quoteExternalId()).isEqualTo("Q2");
        assertThat(sent.customerExternalId()).isEqualTo("AC");
        assertThat(sent.termStartDate()).isEqualTo(JAN);
        assertThat(sent.durationInMonths()).isEqualTo(12);
        assertThat(sent.lines()).containsExactly(new PooledQuote.Line("1", "A", 60, "SEAT", null,
                "bundle", "Group 1", JAN, JAN.plusMonths(2)));
        assertThat(new ObjectMapper().findAndRegisterModules().valueToTree(sent).toString())
                .doesNotContain("unitPrice", "listPrice", "discount", "channel");
        assertThat(quote.getPoolInputHash()).isEqualTo(HASH);
    }

    @Test void replayUsesBc04TierAndRefusesAChangedDecision() {
        when(client.price(any())).thenAnswer(_ -> {
            var priced = result(HASH);
            priced.getLineResults().getFirst().setPool(new ObjectMapper().valueToTree(Map.of(
                    "lineId", "1", "inputHash", HASH, "reasons", List.of("MARGIN_GUIDANCE_BREACH"))));
            return priced;
        });
        routing.reset();
        routing.expect(requestTo(URL)).andExpect(jsonPath("$.reasons[0]").value("MARGIN_GUIDANCE_BREACH"))
                .andRespond(withSuccess("""
                    {"success":true,"data":{"verdict":"REQUIRES_APPROVAL","requiredTiers":["DEAL_DESK"]}}
                    """, MediaType.APPLICATION_JSON));
        routing.expect(requestTo(URL)).andRespond(withSuccess("""
                {"success":true,"data":{"verdict":"REQUIRES_APPROVAL","requiredTiers":["SALES_VP"]}}
                """, MediaType.APPLICATION_JSON));
        var priced = service.calculate(quote, List.of(line));
        assertThat(priced.getApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(priced.getApprovalState()).isEqualTo("PENDING");
        quote.setApprovalTier(priced.getApprovalTier());
        assertThatThrownBy(() -> service.verifySubmission(quote)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
        routing.verify();
    }

    @Test void malformedBlockedAndUnavailableDecisionsCannotPersistAnApproval() {
        routing.reset();
        routing.expect(requestTo(URL)).andRespond(withSuccess("""
                {"success":true,"data":{"verdict":"REQUIRES_APPROVAL","requiredTiers":[]}}
                """, MediaType.APPLICATION_JSON));
        routing.expect(requestTo(URL)).andRespond(withSuccess("""
                {"success":true,"data":{"verdict":"BLOCKED","requiredTiers":[]}}
                """, MediaType.APPLICATION_JSON));
        routing.expect(requestTo(URL)).andRespond(withServerError());
        for (String code : List.of("POOL_APPROVAL_UNAVAILABLE", "POLICY_BLOCKED", "POOL_APPROVAL_UNAVAILABLE")) {
            assertThatThrownBy(() -> service.calculate(quote, List.of(line))).isInstanceOfSatisfying(BusinessException.class,
                    ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
            assertThat(quote.getPoolInputHash()).isNull();
        }
        routing.verify();
    }

    @Test void unknownTenantAndAccountMissAreIdentical() {
        caller("B", "AC");
        miss(quote, List.of(line));
        verify(quotes).findByQuoteNumberAndTenantIdAndDeletedFalse("Q2", "B");
        caller("A", "other");
        miss(quote, List.of(line));
        caller("A", "AC");
        when(quotes.findByQuoteNumberAndTenantIdAndDeletedFalse("Q2", "A")).thenReturn(Optional.empty());
        miss(quote, List.of(line));
        verifyNoInteractions(client);
    }

    @Test void pricingMissMatchesTheOuterVisibilityCheck() {
        when(client.price(any())).thenThrow(PooledQuote.miss());
        var missing = catchThrowable(() -> com.opencrm.quote.approval.QuoteVisibility.requireVisible(quotes, 2L));
        assertThatThrownBy(() -> service.calculate(quote, List.of(line))).isInstanceOf(missing.getClass())
                .hasMessage(missing.getMessage());
    }

    @Test void rejectsHeaderDrift() {
        for (Consumer<Quote> change : List.<Consumer<Quote>>of(q -> q.setCustomerExternalId("other"),
                q -> q.setCurrency("EUR"), q -> q.setRegion("EMEA"), q -> q.setDurationInMonths(13),
                q -> q.setStartDate(JAN.plusDays(1)), q -> q.setId(3L))) {
            var candidate = Quote.builder().id(2L).tenantId("A").quoteNumber("Q2").customerExternalId("AC")
                    .region("NA").currency("USD").startDate(JAN).durationInMonths(12).poolVersion("v1").build();
            change.accept(candidate);
            miss(candidate, List.of(line));
        }
        verifyNoInteractions(client);
    }

    @Test void rejectsPhantomsDuplicatesSubsetsOtherQuotesAndInflatedOrRegroupedLines() {
        miss(quote, List.of(item(9L, "A")));
        miss(quote, List.of(line, item(2L, "A")));
        miss(quote, List.of(line, line));
        miss(quote, List.of());
        for (Consumer<QuoteLineItem> change : List.<Consumer<QuoteLineItem>>of(l -> l.setQuantity(600),
                l -> l.setProductExternalId("B"), l -> l.setUnitOfMeasure("PACK"), l -> l.setGroupName("other"),
                l -> l.setPoolBundleId("other"), l -> l.setServiceStart(JAN.plusDays(1)),
                l -> l.setQuote(Quote.builder().id(42L).build()))) {
            var copy = item(1L, "A");
            change.accept(copy);
            miss(quote, List.of(copy));
        }
        quote.getLineItems().add(item(2L, "A"));
        miss(quote, List.of(line));
        verifyNoInteractions(client);
    }

    @Test void rejectsNonComponentAndOutOfTermPersistedWindows() {
        line.setProductExternalId("B");
        miss(quote, List.of(line));
        line.setProductExternalId("A");
        line.setServiceStart(JAN.minusDays(1));
        miss(quote, List.of(line));
        line.setServiceStart(JAN);
        line.setServiceEndExclusive(JAN.plusMonths(12).plusDays(1));
        miss(quote, List.of(line));
        quote.setEndDate(JAN.plusMonths(1));
        line.setServiceEndExclusive(JAN.plusMonths(2));
        miss(quote, List.of(line));
        verifyNoInteractions(client);
    }

    @Test void submitRepricesAndRejectsChangedHashOrTamperedStoredAmounts() {
        quote.setPoolInputHash(HASH);
        when(client.price(any())).thenReturn(result("b".repeat(64)));
        assertThatThrownBy(() -> service.verifySubmission(quote)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
        when(client.price(any())).thenReturn(result(HASH));
        assertThatThrownBy(() -> service.verifySubmission(quote)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
        line.setListPrice(BigDecimal.TEN);
        line.setUnitPrice(new BigDecimal("9"));
        line.setNetPrice(new BigDecimal("9"));
        line.setDiscountRate(new BigDecimal(".1"));
        line.setDiscountAmount(new BigDecimal("60"));
        line.setExtendedAmount(new BigDecimal("540"));
        quote.setSubtotal(new BigDecimal("600"));
        quote.setTotalAmount(new BigDecimal("540"));
        quote.setTotalDiscount(new BigDecimal("60"));
        service.verifySubmission(quote);
        verify(client, times(3)).price(any());
    }

    @Test void sellerCannotPersistAClientPriceOrChangeTheManagedGroup() {
        when(quotes.findByIdAndTenantIdAndDeletedFalse(2L, "A")).thenReturn(Optional.of(quote));
        var lines = mock(QuoteLineItemRepository.class);
        var editor = new QuoteLineItemService(lines, quotes, null, null, null, null);
        org.springframework.test.util.ReflectionTestUtils.setField(editor, "entityManager",
                mock(jakarta.persistence.EntityManager.class));
        var request = LineItemCreateRequest.builder().productExternalId("A").listPrice(BigDecimal.ONE).build();
        var change = new GroupLinesRequest(List.of(1L), "other", quote.getVersion());
        for (var command : List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                () -> editor.addLineItem(2L, request),
                () -> editor.updateLineItem(2L, 1L, request),
                () -> editor.groupLines(2L, change))) {
            assertThatThrownBy(command).isInstanceOfSatisfying(BusinessException.class,
                    ex -> assertThat(ex.getErrorCode()).isEqualTo("QUOTE_NOT_EDITABLE"));
        }
        verifyNoInteractions(lines);
    }

    @Test void calculateAndReviewActuallyUseThePoolBoundary() {
        var lines = mock(QuoteLineItemRepository.class);
        var legacy = mock(PricingServiceClient.class);
        var api = new QuoteService(quotes, mock(QuoteMapper.class), null, null, lines, legacy,
                mock(ProductServiceClient.class), new ObjectMapper(), mock(com.opencrm.common.event.OutboxEventPublisher.class),
                new com.opencrm.security.CurrentActor("quote", false), mock(com.opencrm.quote.ramp.RampScheduleGuard.class));
        org.springframework.test.util.ReflectionTestUtils.setField(api, "poolPricing", service);
        when(quotes.findByIdAndTenantIdAndDeletedFalse(2L, "A")).thenReturn(Optional.of(quote));
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(2L)).thenReturn(List.of(line));
        when(quotes.save(quote)).thenReturn(quote);
        api.calculate(2L);
        assertThat(quote.getTotalAmount()).isEqualByComparingTo("540");
        assertThat(quote.getPoolInputHash()).isEqualTo(HASH);
        var digest = CommercialDependencyDigest.compute(quote, List.of(line));
        quote.setPoolInputHash("b".repeat(64));
        assertThat(CommercialDependencyDigest.compute(quote, List.of(line))).isNotEqualTo(digest);
        assertThatThrownBy(() -> api.submitForReview(2L)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("POOL_REPLAY_MISMATCH"));
        verify(client, times(2)).price(any());
        verifyNoInteractions(legacy);
    }

    private void miss(Quote candidate, List<QuoteLineItem> items) {
        assertThatThrownBy(() -> service.calculate(candidate, items)).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.getStatus().value()).isEqualTo(404);
            assertThat(ex.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(ex.getMessage()).isEqualTo("Quote not found with identifier: " + candidate.getId());
        });
    }
}
