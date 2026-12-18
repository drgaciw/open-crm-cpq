package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayOutcome;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static com.opencrm.pricing.execution.CalculationReplayService.ReplayMode.PINNED_VERSION_REEVALUATION;
import static com.opencrm.pricing.execution.CalculationReplayService.ReplayMode.STORED_EVIDENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** DRG-1082: replay the pre-change audit without ever pricing a new quote to obtain the expected result. */
@Tag("unit")
class HistoricalWaterfallReplayTest {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final Instant RECORDED_AT = Instant.parse("2026-01-15T12:00:00Z");
    private static final String FROZEN_SHA = "df4433cdacb94e3a781485e5b31f1fa8992d8ab027b78b8d94e793a08a654140";
    private static final String CONTROL_SHA = "a78aa9ff58b08ec1a56389c89c58b8e2f2c7c4deaed6a6ea1e1643fcf7a8e1a4";

    @Test
    void replaysFrozenV1Audit() throws Exception {
        assertReplay(loadFrozenAudit(), List.of());
    }

    @Test
    void detectsIncorrectlyExtendedV1Totals() throws Exception {
        assertReplay(auditWithExtendedTotals(), List.of("waterfall.steps[0]", "waterfall.steps[1]", "waterfall"));
    }

    static PricingAuditLog loadFrozenAudit() throws Exception {
        JsonNode fixture;
        try (var in = HistoricalWaterfallReplayTest.class.getResourceAsStream(
                "/fixtures/pricing/history/drg-1082-flat-v1.json")) {
            assertThat(in).as("frozen DRG-1082 v1 audit").isNotNull();
            fixture = JSON.readTree(in);
        }
        var row = JSON.treeToValue(fixture.required("audit"), PricingAuditLog.class);
        row.setCalculationTrace(fixture.required("traceBase64").binaryValue());
        assertThat(row.getTraceEncoding()).isEqualTo("gzip+json/v1");
        assertThat(row.getTraceStatus()).isEqualTo(TraceStatus.CAPTURED);
        assertThat(row.getExecutedAt()).isEqualTo(RECORDED_AT);
        assertThat(row.getTraceSha256()).isEqualTo(FROZEN_SHA);
        assertThat(row.getCalculationTrace()).hasSize(fixture.required("traceCompressedBytes").intValue());

        byte[] body;
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(row.getCalculationTrace()))) {
            body = gzip.readAllBytes();
        }
        assertThat(body).hasSize(row.getTraceUncompressedBytes());
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body))).isEqualTo(FROZEN_SHA);
        JsonNode trace = JSON.readTree(body);
        assertThat(trace.required("traceVersion").intValue()).isEqualTo(1);
        assertThat(trace.required("context")).isEqualTo(JSON.readTree(row.getInputSnapshot()));
        assertThat(trace.required("result")).isEqualTo(JSON.readTree(row.getOutputSnapshot()));
        JsonNode waterfall = trace.at("/result/waterfall");
        assertThat(waterfall).isEqualTo(JSON.readTree(row.getWaterfallTrace()));
        for (String path : List.of("/listPrice", "/basePrice", "/steps/0/amount", "/steps/0/runningTotal",
                "/steps/1/amount", "/steps/1/runningTotal")) {
            assertThat(waterfall.at(path).decimalValue()).as(path).isEqualByComparingTo("330.00");
        }
        assertThat(waterfall.required("netPrice").decimalValue()).isEqualByComparingTo("740.00");
        return row;
    }

    private static PricingAuditLog auditWithExtendedTotals() throws Exception {
        // Build the control from a fresh copy, preserving every other number (including decimal scale).
        var row = loadFrozenAudit();
        JsonNode trace;
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(row.getCalculationTrace()))) {
            trace = JSON.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .without(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).readTree(gzip);
        }
        var waterfall = (ObjectNode) trace.at("/result/waterfall");
        var extended = new BigDecimal("740.00");
        waterfall.put("listPrice", extended).put("basePrice", extended);
        for (int index : List.of(0, 1)) {
            var step = (ObjectNode) waterfall.required("steps").required(index);
            step.put("amount", extended).put("runningTotal", extended);
        }
        byte[] body = JSON.writeValueAsBytes(trace);
        var compressed = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(compressed)) {
            gzip.write(body);
        }
        row.setCalculationTrace(compressed.toByteArray());
        row.setTraceSha256(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)));
        assertThat(row.getTraceSha256()).isEqualTo(CONTROL_SHA);
        row.setTraceUncompressedBytes(body.length);
        row.setOutputSnapshot(JSON.writeValueAsString(trace.required("result")));
        row.setWaterfallTrace(JSON.writeValueAsString(waterfall));
        return row;
    }

    private static void assertReplay(PricingAuditLog row, List<String> expectedDifferences) throws Exception {
        var audits = mock(PricingAuditLogRepository.class);
        when(audits.findById(1082L)).thenReturn(Optional.of(row));
        var customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("SYNTHETIC-1")).thenReturn(Optional.of(
                Customer.builder().externalId("SYNTHETIC-1").name("Synthetic example").churnScore(25).build()));
        var products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of("SEAT-A", "SEAT-B").stream()
                .<PricingProduct>map(id -> PricingProduct.builder().externalId(id).productType(ProductType.SAAS_SEAT_NAMED)
                        .currency("USD").build()).toList());
        var sets = mock(RuleSetRepository.class);
        var book = mock(PriceBookResolutionClient.class);
        var execution = new PricingExecutionService(customers, products, sets, mock(RuleRepository.class), book, audits,
                new PricingContextValidator(), new MetricsCalculator(AcvVersion.LEGACY), JSON,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        execution.setClock(Clock.fixed(RECORDED_AT.plus(Duration.ofDays(120)), ZoneOffset.UTC));
        execution.setRampEnabled(false);
        var pricing = spy(execution);
        var replay = new CalculationReplayService(audits, pricing, JSON);
        byte[] originalRow = JSON.writeValueAsBytes(row);
        byte[] originalTrace = row.getCalculationTrace().clone();

        var stored = replay.replay(1082L, STORED_EVIDENCE);
        assertThat(stored.outcome()).isEqualTo(ReplayOutcome.MATCH);
        assertThat(stored.differences()).isEmpty();
        verifyNoInteractions(pricing, customers, products, sets, book);

        var legacy = replay.replay(1082L);
        var pinned = replay.replay(1082L, PINNED_VERSION_REEVALUATION);
        boolean match = expectedDifferences.isEmpty();
        assertThat(legacy.outcome()).isEqualTo(match
                ? CalculationReplayResult.Outcome.MATCH : CalculationReplayResult.Outcome.MISMATCH);
        assertThat(pinned.outcome()).isEqualTo(match ? ReplayOutcome.MATCH : ReplayOutcome.MISMATCH);
        assertThat(legacy.elementsCompared()).isEqualTo(10);
        assertThat(pinned.elementsCompared()).isEqualTo(10);
        for (var differences : List.of(legacy.differences(), pinned.differences())) {
            assertThat(differences).extracting(CalculationReplayResult.ElementDifference::element)
                    .containsExactlyElementsOf(expectedDifferences);
        }
        for (var report : List.of(stored, pinned)) {
            assertThat(report.sha256Verified()).isTrue();
            assertThat(report.mutatedRecordedAudit()).isFalse();
            assertThat(report.missingHistoricalInputs()).isEmpty();
        }
        verify(pricing, times(2)).replay(any());
        verify(audits, times(3)).findById(1082L);
        verifyNoMoreInteractions(audits);
        verifyNoInteractions(book);
        assertThat(JSON.writeValueAsBytes(row)).isEqualTo(originalRow);
        assertThat(row.getCalculationTrace()).isEqualTo(originalTrace);
    }
}
