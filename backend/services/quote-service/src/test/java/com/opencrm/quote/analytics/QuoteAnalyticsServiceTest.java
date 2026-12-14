package com.opencrm.quote.analytics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.CurrencyErosionReport;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.QuoteCycleStatsResponse;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.QuoteErosionReportResponse;
import com.opencrm.quote.analytics.QuoteAnalyticsFactReader.LineFact;
import com.opencrm.quote.analytics.QuoteAnalyticsFactReader.QuoteFact;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.DealType;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-501 & DRG-502: QuoteAnalyticsService cycle-stats & erosion-report calculations")
class QuoteAnalyticsServiceTest {

    private static final String TENANT = "tenant-analytics-1";

    @Mock
    private QuoteAnalyticsFactReader factReader;

    private QuoteAnalyticsService service;

    @BeforeEach
    void setUp() {
        service = new QuoteAnalyticsService(factReader, new ObjectMapper());
    }

    @Test
    @DisplayName("DRG-501: missing tenant fails closed with 403 TENANT_REQUIRED without reading quotes")
    void cycleStatsMissingTenantIs403() {
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn(null);
            assertThatThrownBy(() -> service.getCycleStats(null, null, null, null, null, null))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED");
                    });
        }
        verify(factReader, never()).findQuoteFacts(any());
    }

    @Test
    @DisplayName("DRG-501: computes exact avg/p50/p95 cycle times, status/approval counts, and segment/region/status groupings")
    void cycleStatsComputesPercentilesAndGroupings() {
        Instant base = Instant.parse("2026-01-10T00:00:00Z");
        // 5 completed quotes with durations: 10h, 20h, 30h, 40h, 100h -> avg=40.00, p50=30.00, p95=100.00
        List<QuoteFact> facts = List.of(
                quoteFact(1L, QuoteStatus.ACCEPTED, DealType.NEW, "US", "USD",
                        ApprovalState.APPROVED, "DEAL_DESK", "rep-1", base, base.plusSeconds(10 * 3600),
                        base.plusSeconds(10 * 3600), List.of(line("SKU-A", "SAAS", 1, "1000", "0", "1000", null, null))),
                quoteFact(2L, QuoteStatus.ACCEPTED, DealType.NEW, "US", "USD",
                        ApprovalState.APPROVED, "DEAL_DESK", "rep-1", base, base.plusSeconds(20 * 3600),
                        base.plusSeconds(20 * 3600), List.of(line("SKU-A", "SAAS", 1, "1000", "0", "1000", null, null))),
                quoteFact(3L, QuoteStatus.ACCEPTED, DealType.RENEWAL, "EMEA", "EUR",
                        ApprovalState.APPROVED, "SALES_VP", "rep-2", base, base.plusSeconds(30 * 3600),
                        base.plusSeconds(30 * 3600), List.of(line("SKU-B", "SUPPORT", 1, "500", "0", "500", null, null))),
                quoteFact(4L, QuoteStatus.REJECTED, DealType.RENEWAL, "EMEA", "EUR",
                        ApprovalState.REJECTED, "CFO", "rep-2", base, base.plusSeconds(40 * 3600),
                        null, List.of()),
                quoteFact(5L, QuoteStatus.ACCEPTED, DealType.EXPANSION, "APAC", "USD",
                        ApprovalState.APPROVED, "SALES_VP", "rep-3", base, base.plusSeconds(100 * 3600),
                        base.plusSeconds(100 * 3600), List.of()),
                // Open quote: counted in totals/status/approval, excluded from completed cycle samples
                quoteFact(6L, QuoteStatus.PENDING_APPROVAL, DealType.NEW, "US", "USD",
                        ApprovalState.PENDING, "DEAL_DESK", "rep-1", base, base.plusSeconds(500 * 3600),
                        null, List.of())
        );
        when(factReader.findQuoteFacts(TENANT)).thenReturn(facts);

        QuoteCycleStatsResponse stats = withTenant(TENANT,
                () -> service.getCycleStats(null, null, null, null, null, null));

        assertThat(stats.totalQuotes()).isEqualTo(6L);
        assertThat(stats.completedQuotes()).isEqualTo(5L);
        assertThat(stats.countsByStatus())
                .containsEntry("ACCEPTED", 4L)
                .containsEntry("REJECTED", 1L)
                .containsEntry("PENDING_APPROVAL", 1L);
        assertThat(stats.countsByApprovalState())
                .containsEntry("APPROVED", 4L)
                .containsEntry("REJECTED", 1L)
                .containsEntry("PENDING", 1L);
        assertThat(stats.countsByApprovalTier())
                .containsEntry("DEAL_DESK", 3L)
                .containsEntry("SALES_VP", 2L)
                .containsEntry("CFO", 1L);

        assertThat(stats.overallCycleTime().sampleCount()).isEqualTo(5L);
        assertThat(stats.overallCycleTime().avgHours()).isEqualByComparingTo("40.00");
        assertThat(stats.overallCycleTime().p50Hours()).isEqualByComparingTo("30.00");
        assertThat(stats.overallCycleTime().p95Hours()).isEqualByComparingTo("100.00");

        assertThat(stats.bySegment()).anySatisfy(g -> {
            assertThat(g.key()).isEqualTo("NEW");
            assertThat(g.quoteCount()).isEqualTo(3L);
            assertThat(g.completedCount()).isEqualTo(2L);
            assertThat(g.avgHours()).isEqualByComparingTo("15.00");
            assertThat(g.p50Hours()).isEqualByComparingTo("10.00");
            assertThat(g.p95Hours()).isEqualByComparingTo("20.00");
        });
        assertThat(stats.byRegion()).extracting("key").containsExactly("APAC", "EMEA", "US");
        assertThat(stats.byStatus()).extracting("key").containsExactly("ACCEPTED", "PENDING_APPROVAL", "REJECTED");
    }

    @Test
    @DisplayName("DRG-501: filters by from/to date, region, dealType, ownerId, and productId")
    void cycleStatsAppliesAllOptionalFilters() {
        Instant jan = Instant.parse("2026-01-15T10:00:00Z");
        Instant mar = Instant.parse("2026-03-15T10:00:00Z");
        when(factReader.findQuoteFacts(TENANT)).thenReturn(List.of(
                quoteFact(1L, QuoteStatus.ACCEPTED, DealType.NEW, "us", "USD",
                        ApprovalState.APPROVED, "DEAL_DESK", "rep-1", jan, jan.plusSeconds(7200),
                        jan.plusSeconds(7200), List.of(line("SKU-PRO", "SAAS", 2, "100", "0", "200", null, null))),
                quoteFact(2L, QuoteStatus.ACCEPTED, DealType.NEW, "US", "USD",
                        ApprovalState.APPROVED, "DEAL_DESK", "rep-2", jan, jan.plusSeconds(36000),
                        jan.plusSeconds(36000), List.of(line("SKU-PRO", "SAAS", 1, "100", "0", "100", null, null))),
                quoteFact(3L, QuoteStatus.ACCEPTED, DealType.RENEWAL, "EMEA", "EUR",
                        ApprovalState.APPROVED, "SALES_VP", "rep-1", mar, mar.plusSeconds(14400),
                        mar.plusSeconds(14400), List.of(line("SKU-OTHER", "SUPPORT", 1, "100", "0", "100", null, null)))
        ));

        QuoteCycleStatsResponse filtered = withTenant(TENANT, () -> service.getCycleStats(
                "2026-01-01", "2026-01-31", "US", "new", "rep-1", "sku-pro"));

        assertThat(filtered.totalQuotes()).isEqualTo(1L);
        assertThat(filtered.completedQuotes()).isEqualTo(1L);
        assertThat(filtered.overallCycleTime().avgHours()).isEqualByComparingTo("2.00");
    }

    @Test
    @DisplayName("DRG-501: invalid date range or unknown dealType returns 400 VALIDATION_ERROR")
    void cycleStatsRejectsInvalidFilters() {
        assertThatThrownBy(() -> withTenant(TENANT, () ->
                service.getCycleStats("2026-05-01", "2026-04-01", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("VALIDATION_ERROR");
                });

        assertThatThrownBy(() -> withTenant(TENANT, () ->
                service.getCycleStats("not-a-date", null, null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("VALIDATION_ERROR");
                });

        assertThatThrownBy(() -> withTenant(TENANT, () ->
                service.getCycleStats(null, null, null, "NOT_A_TYPE", null, null)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("VALIDATION_ERROR");
                });
    }

    @Test
    @DisplayName("DRG-502: missing tenant fails closed with 403 TENANT_REQUIRED")
    void erosionReportMissingTenantIs403() {
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("");
            assertThatThrownBy(() -> service.getErosionReport(null, null, null, null, null))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED");
                    });
        }
        verify(factReader, never()).findQuoteFacts(any());
    }

    @Test
    @DisplayName("DRG-502: strictly isolates currencies (never sums USD+EUR), computes deterministic ErosionScore & YYYY-Qn trend")
    void erosionReportStrictlySeparatesCurrenciesAndComputesErosionScoreAndQuarters() {
        Instant q1 = Instant.parse("2026-02-15T12:00:00Z");
        Instant q2 = Instant.parse("2026-05-10T12:00:00Z");

        // USD Q1 quote: gross 1000, discount 250 (25%), guidance 10% -> erosionScore = 15.00, margin = 70.00%
        QuoteFact usdQ1 = quoteFact(10L, QuoteStatus.ACCEPTED, DealType.NEW, "US", "USD",
                ApprovalState.APPROVED, "DEAL_DESK", "rep-1", q1, q1, q1,
                List.of(line("SKU-1", "SAAS", 10, "100.00", "250.00", "750.00",
                        "0.70", "{\"guidanceDiscountPercent\":10.0}")));

        // USD Q2 quote: gross 1000, discount 50 (5%), guidance 10% -> discount below guidance, erosionScore clamped 0.00
        QuoteFact usdQ2 = quoteFact(11L, QuoteStatus.ACCEPTED, DealType.RENEWAL, "US", "USD",
                ApprovalState.APPROVED, "DEAL_DESK", "rep-2", q2, q2, q2,
                List.of(line("SKU-2", "SUPPORT", 10, "100.00", "50.00", "950.00",
                        "0.80", "{\"guidance\":{\"targetDiscountPercent\":10.0}}")));

        // EUR Q1 quote: gross 500, discount 150 (30%), no guidance waterfall -> list baseline 0%, erosionScore = 30.00
        QuoteFact eurQ1 = quoteFact(12L, QuoteStatus.ACCEPTED, DealType.NEW, "EMEA", "eur",
                ApprovalState.APPROVED, "SALES_VP", "rep-3", q1, q1, q1,
                List.of(line("SKU-3", "HARDWARE", 5, "100.00", "150.00", "350.00",
                        "0.40", null)));

        when(factReader.findQuoteFacts(TENANT)).thenReturn(List.of(usdQ1, usdQ2, eurQ1));

        QuoteErosionReportResponse report = withTenant(TENANT,
                () -> service.getErosionReport(null, null, null, null, null));

        assertThat(report.totalQuotes()).isEqualTo(3L);
        assertThat(report.mixedCurrenciesNeverSummed()).isTrue();
        assertThat(report.currencies()).extracting(currencyErosionReport -> currencyErosionReport.currency()).containsExactly("EUR", "USD");

        CurrencyErosionReport eur = report.currencies().get(0);
        assertThat(eur.quoteCount()).isEqualTo(1L);
        assertThat(eur.grossAmount()).isEqualByComparingTo("500.00");
        assertThat(eur.totalDiscountAmount()).isEqualByComparingTo("150.00");
        assertThat(eur.netAmount()).isEqualByComparingTo("350.00");
        assertThat(eur.realizedDiscountRate()).isEqualByComparingTo("30.00");
        assertThat(eur.guidanceDiscountRate()).isEqualByComparingTo("0.00");
        assertThat(eur.erosionScore()).isEqualByComparingTo("30.00");
        assertThat(eur.averageMarginPercent()).isEqualByComparingTo("40.00");
        assertThat(eur.byProductFamily()).singleElement().satisfies(g -> {
            assertThat(g.key()).isEqualTo("HARDWARE");
            assertThat(g.erosionScore()).isEqualByComparingTo("30.00");
        });
        assertThat(eur.quarterlyTrend()).singleElement().satisfies(pt -> {
            assertThat(pt.quarter()).isEqualTo("2026-Q1");
            assertThat(pt.erosionScore()).isEqualByComparingTo("30.00");
        });

        CurrencyErosionReport usd = report.currencies().get(1);
        // Strictly USD only: 2000 gross, 300 discount (15%), 1700 net, guidance 10% -> erosionScore 5.00
        assertThat(usd.quoteCount()).isEqualTo(2L);
        assertThat(usd.grossAmount()).isEqualByComparingTo("2000.00");
        assertThat(usd.totalDiscountAmount()).isEqualByComparingTo("300.00");
        assertThat(usd.netAmount()).isEqualByComparingTo("1700.00");
        assertThat(usd.realizedDiscountRate()).isEqualByComparingTo("15.00");
        assertThat(usd.guidanceDiscountRate()).isEqualByComparingTo("10.00");
        assertThat(usd.erosionScore()).isEqualByComparingTo("5.00");
        assertThat(usd.averageMarginPercent()).isEqualByComparingTo("75.00");
        assertThat(usd.quarterlyTrend()).extracting("quarter").containsExactly("2026-Q1", "2026-Q2");
        assertThat(usd.quarterlyTrend().get(0).erosionScore()).isEqualByComparingTo("15.00");
        assertThat(usd.quarterlyTrend().get(1).erosionScore()).isEqualByComparingTo("0.00");
        assertThat(usd.bySegment()).extracting("key").containsExactly("NEW", "RENEWAL");
        assertThat(usd.byProductFamily()).extracting("key").containsExactly("SAAS", "SUPPORT");
    }

    @Test
    @DisplayName("DRG-502: quote-level fallback handles quotes without line items and currency filter isolates one currency")
    void erosionReportHandlesHeaderOnlyQuoteAndCurrencyFilter() {
        Instant q3 = Instant.parse("2026-08-01T00:00:00Z");
        QuoteFact headerOnly = new QuoteFact(
                20L, TENANT, QuoteStatus.ACCEPTED, DealType.AMENDMENT, "US", "USD",
                ApprovalState.APPROVED, "CFO", "rep-1", q3, q3, q3,
                new BigDecimal("400.00"), new BigDecimal("100.00"), new BigDecimal("330.00"),
                "{\"guidanceDiscountRate\": 5}", List.of());
        QuoteFact gbpQuote = new QuoteFact(
                21L, TENANT, QuoteStatus.ACCEPTED, DealType.AMENDMENT, "EMEA", "GBP",
                ApprovalState.APPROVED, "CFO", "rep-2", q3, q3, q3,
                new BigDecimal("200.00"), new BigDecimal("20.00"), new BigDecimal("198.00"),
                null, List.of());
        when(factReader.findQuoteFacts(TENANT)).thenReturn(List.of(headerOnly, gbpQuote));

        QuoteErosionReportResponse report = withTenant(TENANT,
                () -> service.getErosionReport("2026-07-01", "2026-09-30", "US", "AMENDMENT", "usd"));

        assertThat(report.totalQuotes()).isEqualTo(1L);
        assertThat(report.currencies()).singleElement().satisfies(usd -> {
            assertThat(usd.currency()).isEqualTo("USD");
            assertThat(usd.grossAmount()).isEqualByComparingTo("400.00");
            assertThat(usd.totalDiscountAmount()).isEqualByComparingTo("100.00");
            assertThat(usd.realizedDiscountRate()).isEqualByComparingTo("25.00");
            assertThat(usd.guidanceDiscountRate()).isEqualByComparingTo("5.00");
            assertThat(usd.erosionScore()).isEqualByComparingTo("20.00");
            assertThat(usd.quarterlyTrend().get(0).quarter()).isEqualTo("2026-Q3");
        });
    }

    @Test
    @DisplayName("JpaQuoteAnalyticsFactReader batch-loads live line items in one query and skips line query on empty tenant")
    void jpaFactReaderBatchesLineItems() {
        QuoteRepository quoteRepo = org.mockito.Mockito.mock(QuoteRepository.class);
        QuoteLineItemRepository lineRepo = org.mockito.Mockito.mock(QuoteLineItemRepository.class);
        JpaQuoteAnalyticsFactReader reader = new JpaQuoteAnalyticsFactReader(quoteRepo, lineRepo);

        when(quoteRepo.findByTenantIdAndDeletedFalseOrderByCreatedAtAsc("empty-tenant")).thenReturn(List.of());
        assertThat(reader.findQuoteFacts("empty-tenant")).isEmpty();
        verify(lineRepo, never()).findByQuoteIdInAndDeletedFalseOrderByQuoteIdAscSortOrderAsc(any());

        Quote q = Quote.builder().tenantId(TENANT).currency("USD").status(QuoteStatus.DRAFT).dealType(DealType.NEW).build();
        q.setId(77L);
        QuoteLineItem li = QuoteLineItem.builder()
                .quote(q).productExternalId("SKU-77").productType("SAAS").quantity(2)
                .listPrice(new BigDecimal("50.00")).extendedAmount(new BigDecimal("90.00")).build();
        when(quoteRepo.findByTenantIdAndDeletedFalseOrderByCreatedAtAsc(TENANT)).thenReturn(List.of(q));
        when(lineRepo.findByQuoteIdInAndDeletedFalseOrderByQuoteIdAscSortOrderAsc(List.of(77L)))
                .thenReturn(List.of(li));

        List<QuoteFact> facts = reader.findQuoteFacts(TENANT);
        assertThat(facts).singleElement().satisfies(f -> {
            assertThat(f.id()).isEqualTo(77L);
            assertThat(f.lines()).singleElement().satisfies(l -> {
                assertThat(l.productExternalId()).isEqualTo("SKU-77");
                assertThat(l.productType()).isEqualTo("SAAS");
            });
        });
    }

    private static <T> T withTenant(String tenantId, java.util.function.Supplier<T> action) {
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn(tenantId);
            return action.get();
        }
    }

    private static QuoteFact quoteFact(
            Long id, QuoteStatus status, DealType dealType, String region, String currency,
            ApprovalState approvalState, String approvalTier, String ownerId,
            Instant createdAt, Instant updatedAt, Instant acceptedAt, List<LineFact> lines) {
        return new QuoteFact(
                id, TENANT, status, dealType, region, currency, approvalState, approvalTier,
                ownerId, createdAt, updatedAt, acceptedAt,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null, lines);
    }

    private static LineFact line(
            String productId, String productType, int qty, String listPrice,
            String discountAmount, String extendedAmount, String marginFraction, String waterfallJson) {
        return new LineFact(
                productId, productType, null, null, qty,
                new BigDecimal(listPrice), new BigDecimal(listPrice), BigDecimal.ZERO,
                new BigDecimal(discountAmount), null, new BigDecimal(extendedAmount),
                marginFraction == null ? null : new BigDecimal(marginFraction),
                waterfallJson);
    }
}
