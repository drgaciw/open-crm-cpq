package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-311 AC1 and AC2: execute captures the trace (versions, context, every step); ReplayCalculation re-runs it from
 * the trace and reports identical price elements, or the elements that differ. Replays the 100 recorded executions
 * of {@code DeterministicReplayGoldenMasterTest} through the real Drools engine. No Docker.
 */
@Tag("unit")
@DisplayName("DRG-311 calculation trace capture and replay")
class CalculationReplayServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String DIR = "/fixtures/pricing/replay/";
    private static final DroolsRulesEngine ENGINE =
            new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler()));
    private static final String DRL = text("recorded-rules.drl");
    private static final String HASH = "e".repeat(64);
    private static final Instant RECORDED_AT = Instant.parse("2026-01-15T12:00:00Z");

    static Stream<JsonNode> recordings() throws IOException {
        return StreamSupport.stream(MAPPER.readTree(text("scenarios.json")).spliterator(), false);
    }

    @ParameterizedTest(name = "{index}: {0}")
    @MethodSource("recordings")
    @DisplayName("every recorded execution replays to identical price elements, months later, without a new audit row")
    void recordedExecutionReplaysToAMatch(JsonNode recording) throws Exception {
        Harness harness = new Harness(recording);
        PricingResult live = harness.service.execute(request(recording));
        PricingAuditLog audit = harness.savedAudit();

        // months later: the service clock moved, the price book service now answers differently
        harness.service.setClock(Clock.fixed(RECORDED_AT.plus(Duration.ofDays(120)), ZoneOffset.UTC));
        harness.listPrice.set("999.99");

        CalculationReplayResult replay = harness.replayService().replay(audit.getId());

        assertThat(replay.outcome()).as(replay.differences().toString()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(replay.differences()).isEmpty();
        assertThat(replay.auditId()).isEqualTo(audit.getId());
        assertThat(replay.elementsCompared()).isGreaterThanOrEqualTo(live.getWaterfall().getSteps().size());
        // replay used the recorded price book and the recorded pricing instant, and wrote nothing
        verify(harness.priceBook, times(1)).resolveBatch(any(), any());
        verify(harness.audit, times(1)).save(any());
        verify(harness.ruleSets, times(2)).findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(
                RuleSetStatus.ACTIVE, LocalDate.of(2026, 1, 15));
    }

    @Test
    @DisplayName("the trace records configHash, price book version, procedure version, context and every step")
    void captureRecordsVersionsContextAndSteps() throws Exception {
        JsonNode recording = recordings().findFirst().orElseThrow();
        Harness harness = new Harness(recording);
        PricingContext request = request(recording);

        PricingResult live = harness.service.execute(request, null, Map.of(), HASH);
        PricingAuditLog audit = harness.savedAudit();

        assertThat(audit.getConfigHash()).isEqualTo(HASH);
        assertThat(audit.getPriceBookVersion()).matches("pricebook:none:sha256:[0-9a-f]{64}");
        assertThat(audit.getProcedureVersion()).matches("ruleset:1:v1:sha256:[0-9a-f]{64}");
        assertThat(audit.getTraceStatus()).isEqualTo(TraceStatus.CAPTURED);
        assertThat(audit.getTraceEncoding()).isEqualTo(CalculationTraceCodec.ENCODING);
        assertThat(audit.getTraceSha256()).matches("[0-9a-f]{64}");
        assertThat(audit.getTraceUncompressedBytes()).isGreaterThan(audit.getCalculationTrace().length);
        // the legacy text columns are unchanged
        assertThat(audit.getWaterfallTrace()).isEqualTo(MAPPER.writeValueAsString(live.getWaterfall()));
        assertThat(audit.getOutputSnapshot()).isEqualTo(MAPPER.writeValueAsString(live));

        CalculationTrace trace = new CalculationTraceCodec(MAPPER).decode(audit.getCalculationTrace());
        assertThat(trace.configHash()).isEqualTo(HASH);
        assertThat(trace.priceBookVersion()).isEqualTo(audit.getPriceBookVersion());
        assertThat(trace.procedureVersion()).isEqualTo(audit.getProcedureVersion());
        assertThat(trace.pricedAt()).isEqualTo(RECORDED_AT);
        assertThat(trace.context().getQuoteExternalId()).isEqualTo(request.getQuoteExternalId());
        assertThat(trace.context().getLineItems()).isEqualTo(request.getLineItems());
        assertThat(trace.priceBook().getEntries()).containsKey("PRODUCT-1");
        assertThat(trace.result().getWaterfall().getSteps()).isEqualTo(live.getWaterfall().getSteps());
        assertThat(trace.result().getLineResults()).hasSameSizeAs(live.getLineResults());
    }

    @Test
    @DisplayName("execute without a configuration hash records none; simulate records nothing")
    void configHashOnlyWhenPresentAndSimulateNotRecorded() throws Exception {
        JsonNode recording = recordings().findFirst().orElseThrow();
        Harness harness = new Harness(recording);

        harness.service.simulate(request(recording));
        verify(harness.audit, times(0)).save(any());

        harness.service.execute(request(recording));
        PricingAuditLog audit = harness.savedAudit();
        assertThat(audit.getConfigHash()).isNull();
        assertThat(audit.getTraceStatus()).isEqualTo(TraceStatus.CAPTURED);
    }

    @Test
    @DisplayName("a changed catalogue price makes replay report MISMATCH with the differing elements and both procedure versions")
    void changedRulesReportTheDifferingElements() throws Exception {
        JsonNode recording = recordings().findFirst().orElseThrow();
        Harness harness = new Harness(recording);
        harness.service.execute(request(recording));
        PricingAuditLog audit = harness.savedAudit();

        // the catalogue product is the list-price source here; its price changes after the recording
        harness.useCatalogPrice(new BigDecimal("100.00"));
        harness.service.execute(request(recording));
        PricingAuditLog second = harness.savedAudits().get(1);
        harness.useCatalogPrice(new BigDecimal("120.00"));

        CalculationReplayResult same = harness.replayService().replay(audit.getId());
        CalculationReplayResult drifted = harness.replayService().replay(second.getId());

        // the first audit came from the price book, which replay takes from the trace
        assertThat(same.outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(drifted.outcome()).isEqualTo(CalculationReplayResult.Outcome.MISMATCH);
        assertThat(drifted.differences()).extracting(CalculationReplayResult.ElementDifference::element)
                .contains("lineResults[0]")
                .anySatisfy(element -> assertThat(element).startsWith("waterfall.steps["));
        CalculationReplayResult.ElementDifference line = drifted.differences().stream()
                .filter(d -> d.element().equals("lineResults[0]")).findFirst().orElseThrow();
        assertThat(line.recorded().get("listPrice").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(line.replayed().get("listPrice").decimalValue()).isEqualByComparingTo("120.00");
        assertThat(drifted.procedureVersion()).isEqualTo(second.getProcedureVersion());
        assertThat(drifted.replayedProcedureVersion()).isEqualTo(second.getProcedureVersion());
        verify(harness.audit, times(2)).save(any());
    }

    @Test
    @DisplayName("decimal scale is part of identity: 10.5 and 10.50 differ")
    void scaleIsCompared() throws Exception {
        PricingResult recorded = PricingResult.builder().lineResults(List.of(
                com.opencrm.pricing.waterfall.PricingLineResult.builder().finalPrice(new BigDecimal("10.50")).build()))
                .build();
        JsonNode recordedTree = CalculationTraceCodec.exactTreeReader(MAPPER).readTree(MAPPER.writeValueAsString(recorded));
        PricingResult sameScale = PricingResult.builder().lineResults(List.of(
                com.opencrm.pricing.waterfall.PricingLineResult.builder().finalPrice(new BigDecimal("10.50")).build()))
                .build();
        PricingResult otherScale = PricingResult.builder().lineResults(List.of(
                com.opencrm.pricing.waterfall.PricingLineResult.builder().finalPrice(new BigDecimal("10.5")).build()))
                .build();

        assertThat(CalculationReplayService.compare(MAPPER, recordedTree, sameScale).differences()).isEmpty();
        assertThat(CalculationReplayService.compare(MAPPER, recordedTree, otherScale).differences())
                .extracting(CalculationReplayResult.ElementDifference::element).containsExactly("lineResults[0]");
    }

    @Test
    @DisplayName("execution time is not a price element")
    void executionTimeIsIgnored() throws Exception {
        PricingResult recorded = PricingResult.builder().success(true).approvalState("APPROVED").executionTimeMs(5L)
                .build();
        PricingResult replayed = PricingResult.builder().success(true).approvalState("APPROVED").executionTimeMs(9L)
                .build();
        assertThat(CalculationReplayService.compare(MAPPER, MAPPER.readTree(MAPPER.writeValueAsString(recorded)),
                replayed).differences()).isEmpty();
    }

    @Test
    @DisplayName("legacy rows, overflowed traces and unknown ids are refused, not guessed")
    void notReplayable() throws Exception {
        PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
        PricingExecutionService service = mock(PricingExecutionService.class);
        CalculationReplayService replay = new CalculationReplayService(audits, service, MAPPER);

        PricingAuditLog legacy = PricingAuditLog.builder().id(1L).uuid("u1").inputSnapshot("{}").outputSnapshot("{}")
                .build();
        when(audits.findById(1L)).thenReturn(Optional.of(legacy));
        assertThatThrownBy(() -> replay.replay(1L)).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("TRACE_NOT_CAPTURED"));

        CalculationTrace header = new CalculationTrace(CalculationTrace.CURRENT_VERSION, HASH, "pricebook:none",
                "ruleset:none", RECORDED_AT, "Z", null, null, null, null);
        PricingAuditLog overflow = PricingAuditLog.builder().id(2L).uuid("u2").inputSnapshot("{}").outputSnapshot("{}")
                .calculationTrace(new CalculationTraceCodec(MAPPER).encode(header).bytes())
                .traceStatus(TraceStatus.OVERFLOW).build();
        when(audits.findById(2L)).thenReturn(Optional.of(overflow));
        assertThatThrownBy(() -> replay.replay(2L)).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("TRACE_NOT_REPLAYABLE"));

        when(audits.findById(3L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> replay.replay(3L)).isInstanceOf(ResourceNotFoundException.class);
        verify(service, times(0)).replay(any());
    }

    @Test
    @DisplayName("contracted prices are replayed from the trace, not looked up again")
    void contractedPricesComeFromTheTrace() throws Exception {
        Harness harness = new Harness(recordings().findFirst().orElseThrow());
        PricingContext flat = PricingContext.builder().customerExternalId("CUSTOMER-1").quoteExternalId("Q-CP")
                .region("NA").currency("USD").durationInMonths(12)
                .lineItems(List.of(PricingLineRequest.builder().productExternalId("PRODUCT-1")
                        .lineItemType("SAAS_SEAT_NAMED").quantity(3).build())).build();
        harness.service.execute(flat, null,
                Map.of("PRODUCT-1", new ContractedUnitPrice(new BigDecimal("7.250000"), "CP-9")), HASH);
        PricingAuditLog audit = harness.savedAudit();

        CalculationReplayResult replay = harness.replayService().replay(audit.getId());

        assertThat(replay.outcome()).as(replay.differences().toString()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(replay.configHash()).isEqualTo(HASH);
    }

    // ---- harness ----

    private static PricingContext request(JsonNode recording) throws IOException {
        return MAPPER.treeToValue(recording.get("request"), PricingContext.class);
    }

    static String text(String file) {
        try (InputStream in = CalculationReplayServiceTest.class.getResourceAsStream(DIR + file)) {
            if (in == null) {
                throw new IllegalStateException("Missing replay recording: " + file);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Harness {
        final PricingExecutionService service;
        final PricingAuditLogRepository audit = mock(PricingAuditLogRepository.class);
        final RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        final PriceBookResolutionClient priceBook = mock(PriceBookResolutionClient.class);
        final PricingProductRepository products = mock(PricingProductRepository.class);
        final AtomicReference<String> listPrice;
        private final java.util.List<PricingAuditLog> saved = new java.util.ArrayList<>();
        private final AtomicReference<Boolean> catalogOnly = new AtomicReference<>(false);
        private final AtomicReference<BigDecimal> catalogPrice = new AtomicReference<>(null);

        Harness(JsonNode recording) throws IOException {
            listPrice = new AtomicReference<>(recording.get("listPrice").asText());
            String currency = request(recording).getCurrency();
            CustomerRepository customers = mock(CustomerRepository.class);
            when(customers.findByExternalIdAndDeletedFalse("CUSTOMER-1")).thenReturn(Optional.of(Customer.builder()
                    .externalId("CUSTOMER-1").name("Recorded Customer").churnScore(25).build()));
            when(products.findByExternalIdInAndDeletedFalse(any())).thenAnswer(invocation -> List.of(
                    PricingProduct.builder().externalId("PRODUCT-1").productType(ProductType.SAAS_SEAT_NAMED)
                            .listPrice(catalogPrice.get()).currency(currency).build()));
            when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                    .thenReturn(List.of(RuleSet.builder().id(1L).name("Recorded rules").ruleSetVersion(1).build()));
            RuleRepository rules = mock(RuleRepository.class);
            when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                    .thenReturn(List.of(Rule.builder().id(1L).name("Recorded pricing models").priority(100)
                            .content(DRL).build()));
            when(priceBook.resolveBatch(any(), any())).thenAnswer(invocation -> ResolveBatchResponse.builder()
                    .priceBookCurrency(currency)
                    .entries(Map.of("PRODUCT-1", ProductEntryResolveDto.builder()
                            .entryMatched(!catalogOnly.get()).listPrice(new BigDecimal(listPrice.get()))
                            .currency(currency).build()))
                    .build());
            when(audit.save(any(PricingAuditLog.class))).thenAnswer(invocation -> {
                PricingAuditLog row = invocation.getArgument(0);
                row.setId((long) saved.size() + 1);
                row.setUuid("audit-" + row.getId());
                saved.add(row);
                return row;
            });
            when(audit.findById(any())).thenAnswer(invocation -> saved.stream()
                    .filter(row -> row.getId().equals(invocation.getArgument(0))).findFirst());
            service = new PricingExecutionService(customers, products, ruleSets, rules, priceBook, audit,
                    new PricingContextValidator(), new MetricsCalculator(AcvVersion.TERM_YEARS), MAPPER, ENGINE);
            service.setClock(Clock.fixed(RECORDED_AT, ZoneOffset.UTC));
            service.setRampEnabled(true);
        }

        void useCatalogPrice(BigDecimal price) {
            catalogOnly.set(true);
            catalogPrice.set(price);
        }

        PricingAuditLog savedAudit() {
            ArgumentCaptor<PricingAuditLog> captor = ArgumentCaptor.forClass(PricingAuditLog.class);
            verify(audit).save(captor.capture());
            return captor.getValue();
        }

        List<PricingAuditLog> savedAudits() {
            return saved;
        }

        CalculationReplayService replayService() {
            return new CalculationReplayService(audit, service, MAPPER);
        }
    }
}
