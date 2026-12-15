package com.opencrm.pricing.nfr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingContextValidator;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.releasecheck.ReleasePlan;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRulesEngine;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DRG-1022. Assert pricing correctness and record service-call latency without an SLA. */
@Tag("unit")
class PricingThroughputMeasurementTest {
    private static final int WARMUPS = 10;
    private static final int SAMPLES = 100;
    private static final int WORKERS = 2;

    @Test
    void measureOfflinePricing() throws Exception {
        assertThat(new ReleasePlan("book", "v1", "v2", false, List.of()).promotionsEnabled()).isFalse();
        assertThat(new ReleasePlan("book", "v1", "v2", true, List.of()).promotionsEnabled()).isTrue();

        var audits = mock(PricingAuditLogRepository.class);
        var pricing = offlinePricing(audits);
        measure(pricing, 1, 1);
        verify(audits, times(WARMUPS + SAMPLES)).save(any(PricingAuditLog.class));
        measure(pricing, 1, 500);
        measure(pricing, 10, 50);
        // Only execute writes audit records. The entire bulk workload must remain read-only.
        verify(audits, times(2 * (WARMUPS + SAMPLES))).save(any(PricingAuditLog.class));
    }

    private static void measure(PricingExecutionService pricing, int quotes, int lines) throws Exception {
        var inFlight = new AtomicInteger();
        var peak = new AtomicInteger();
        Callable<Long> sample = () -> {
            var requests = IntStream.range(0, quotes).mapToObj(i -> quote(i, lines)).toList();
            List<PricingResult> results;
            long elapsed;
            peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                long start = System.nanoTime();
                results = quotes == 1 ? List.of(pricing.execute(requests.getFirst()))
                        : pricing.simulateBulk(requests).getResults();
                elapsed = System.nanoTime() - start;
            } finally {
                inFlight.decrementAndGet();
            }
            assertThat(results).hasSize(quotes);
            for (PricingResult result : results) {
                assertThat(result.isSuccess()).as(result.getErrorMessage()).isTrue();
                assertThat(result.getLineResults()).hasSize(lines);
                assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo(BigDecimal.valueOf(500L * lines));
            }
            return elapsed;
        };

        for (int i = 0; i < WARMUPS; i++) sample.call();
        peak.set(0);
        long[] nanos = new long[SAMPLES];
        try (var executor = Executors.newFixedThreadPool(WORKERS)) {
            var futures = executor.invokeAll(java.util.Collections.nCopies(SAMPLES, sample));
            for (int i = 0; i < SAMPLES; i++) nanos[i] = futures.get(i).get();
        }
        Arrays.sort(nanos);
        System.out.printf(Locale.ROOT,
                "DRG-1022 %s %dx%d samples=%d workers=%d peak=%d p50=%.3f p95=%.3f p99=%.3f ms%n",
                quotes == 1 ? "execute" : "simulateBulk", quotes, lines, SAMPLES, WORKERS, peak.get(),
                percentile(nanos, 50), percentile(nanos, 95), percentile(nanos, 99));
    }

    private static double percentile(long[] sorted, int percent) {
        int rank = (int) Math.ceil(sorted.length * percent / 100.0);
        return sorted[rank - 1] / 1_000_000.0;
    }

    private static PricingContext quote(int index, int lines) {
        var items = IntStream.range(0, lines).mapToObj(i -> PricingLineRequest.builder()
                .productExternalId("SKU-" + i).lineItemType("SUBSCRIPTION").quantity(5).build()).toList();
        return PricingContext.builder().quoteExternalId("Q-" + index).customerExternalId("CUST-001")
                .currency("USD").region("NA").durationInMonths(12).subscriptionType("NEW").lineItems(items).build();
    }

    // Scale the list-price golden fixture to distinct SKUs, with no active rules or external calls.
    private static PricingExecutionService offlinePricing(PricingAuditLogRepository audits) {
        var customers = mock(CustomerRepository.class);
        var customer = Customer.builder().externalId("CUST-001").name("Golden Fixture Corp")
                .region(CustomerRegion.NA).churnScore(20).build();
        when(customers.findByExternalIdAndDeletedFalse("CUST-001")).thenReturn(Optional.of(customer));
        var books = mock(PriceBookResolutionClient.class);
        var entry = ProductEntryResolveDto.builder().entryMatched(true).currency("USD")
                .listPrice(new BigDecimal("100.00")).build();
        when(books.resolveBatch(eq("NA"), anyList())).thenAnswer(call -> {
            List<String> skus = call.getArgument(1);
            return ResolveBatchResponse.builder().priceBookId(1L).priceBookCurrency("USD")
                    .entries(skus.stream().collect(Collectors.toMap(sku -> sku, sku -> entry))).build();
        });
        when(audits.save(any(PricingAuditLog.class))).thenAnswer(call -> call.getArgument(0));
        var service = new PricingExecutionService(customers, mock(PricingProductRepository.class),
                mock(RuleSetRepository.class), mock(RuleRepository.class), books, audits,
                new PricingContextValidator(), new MetricsCalculator(),
                new ObjectMapper().findAndRegisterModules(), mock(DroolsRulesEngine.class));
        service.setClock(Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC));
        return service;
    }
}
