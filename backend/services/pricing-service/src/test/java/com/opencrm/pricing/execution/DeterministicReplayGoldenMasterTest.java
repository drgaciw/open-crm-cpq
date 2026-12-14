package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.integration.pricebook.*;
import com.opencrm.pricing.product.*;
import com.opencrm.pricing.rule.*;
import com.opencrm.pricing.ruleset.*;
import com.opencrm.pricing.waterfall.*;
import com.opencrm.rules.drools.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Synthetic recorded executions: all repository/price-book/rule inputs are pinned, no network or Docker.
 * Expected files are full serialized results, not numeric-normalized trees. Decimal scale, list order,
 * metadata, explanation codes, approval results and nested period waterfalls are part of the contract.
 */
class DeterministicReplayGoldenMasterTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String DIR = "/fixtures/pricing/replay/";
    private static final DroolsRulesEngine ENGINE = new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler()));
    private static final String DRL = text("recorded-rules.drl");

    private static String text(String file) {
        try (var in = DeterministicReplayGoldenMasterTest.class.getResourceAsStream(DIR + file)) {
            if (in == null) throw new IllegalStateException("Missing replay recording: " + file);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    static Stream<JsonNode> recordings() throws IOException {
        JsonNode rows = MAPPER.readTree(text("scenarios.json"));
        assertThat(rows).hasSize(100);
        return StreamSupport.stream(rows.spliterator(), false);
    }

    /** Multi-line recordings live in their own file so the 100-recording corpus above keeps its inputs. */
    static Stream<JsonNode> multiLineRecordings() throws IOException {
        JsonNode rows = MAPPER.readTree(text("multiline-scenarios.json"));
        assertThat(rows).isNotEmpty();
        return StreamSupport.stream(rows.spliterator(), false);
    }

    @ParameterizedTest(name = "{index}: {0}")
    @MethodSource("recordings")
    void recordedPricingReplaysBitIdentically(JsonNode recording) throws Exception {
        assertReplaysBitIdentically(recording);
    }

    @ParameterizedTest(name = "{index}: {0}")
    @MethodSource("multiLineRecordings")
    void multiLineRecordingReplaysBitIdenticallyAndAttributesSteps(JsonNode recording) throws Exception {
        PricingResult first = assertReplaysBitIdentically(recording);
        Harness harness = harness(recording);
        PricingResult again = harness.service.execute(request(recording));
        String quote = request(recording).getQuoteExternalId();
        ArgumentCaptor<PricingAuditLog> saved = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(harness.audit).save(saved.capture());
        when(harness.audit.findById(1L)).thenReturn(Optional.of(saved.getValue()));
        WaterfallExplainService explain = new WaterfallExplainService(harness.audit, MAPPER);
        int lines = request(recording).getLineItems().size();
        List<PricingWaterfallStep> all = again.getWaterfall().getSteps();
        for (int i = 0; i < lines; i++) {
            int index = i;
            List<PricingWaterfallStep> expected = all.stream()
                    .filter(step -> Integer.valueOf(index).equals(step.getLineIndex())).toList();
            List<PricingWaterfallStep> explained = explain.explainLine(quote, 1L, i).getSteps();
            if (!expected.isEmpty()) {
                assertThat(explained).isEqualTo(expected);
            } else {
                // DEC-003 GAP-01: flat lines without quote-level ramp steps derive attributed steps from lineResults.
                assertThat(explained).isNotEmpty();
                assertThat(explained.getFirst().getStepType()).isEqualTo(WaterfallStepType.LIST_PRICE);
                assertThat(explained.getLast().getStepType()).isEqualTo(WaterfallStepType.NET_PRICE);
                assertThat(explained.getLast().getRunningTotal()).isEqualTo(again.getLineResults().get(i).getFinalPrice());
            }
            explained.forEach(step -> {
                assertThat(step.getLineIndex()).isEqualTo(index);
                assertThat(step.getProductExternalId()).isEqualTo("PRODUCT-1");
            });
        }
        // Every per-line step is attributed; only quote-level totals stay unattributed.
        assertThat(all.stream().filter(step -> step.getLineIndex() == null).map(pricingWaterfallStep -> pricingWaterfallStep.getStepType()))
                .containsExactly(WaterfallStepType.LIST_PRICE, WaterfallStepType.BASE_PRICE, WaterfallStepType.NET_PRICE);
        // Line 0 and line 2 are ramps (2 and 1 periods); interior flat line 1 derives attributed LIST_PRICE..NET_PRICE steps.
        assertThat(explain.explainLine(quote, 1L, 0).getSteps()).hasSize(2);
        List<PricingWaterfallStep> flatLineSteps = explain.explainLine(quote, 1L, 1).getSteps();
        assertThat(flatLineSteps).extracting(pricingWaterfallStep -> pricingWaterfallStep.getStepType())
                .containsExactly(WaterfallStepType.LIST_PRICE, WaterfallStepType.NET_PRICE);
        assertThat(flatLineSteps).allSatisfy(step -> {
            assertThat(step.getLineIndex()).isEqualTo(1);
            assertThat(step.getProductExternalId()).isEqualTo("PRODUCT-1");
        });
        assertThat(flatLineSteps.getLast().getRunningTotal()).isEqualTo(again.getLineResults().get(1).getFinalPrice());
        assertThat(explain.explainLine(quote, 1L, 2).getSteps()).hasSize(1);
        assertThatThrownBy(() -> explain.explainLine(quote, 1L, -1))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> explain.explainLine(quote, 1L, lines))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);
        assertThat(first.getWaterfall().getSteps()).isEqualTo(all);
    }

    private PricingResult assertReplaysBitIdentically(JsonNode recording) throws Exception {
        String id = recording.get("id").asText();
        Harness harness = harness(recording);
        PricingResult first = harness.service.execute(request(recording));
        String actual = MAPPER.writeValueAsString(first);
        assertThat(actual.getBytes(StandardCharsets.UTF_8))
                .isEqualTo(text("expected/" + id + ".json").stripTrailing().getBytes(StandardCharsets.UTF_8));
        String replay = MAPPER.writeValueAsString(harness.service.simulate(request(recording)));
        assertThat(replay).isEqualTo(actual);
        // A new orchestrator with freshly deserialized inputs must not rely on in-memory state.
        assertThat(MAPPER.writeValueAsString(harness(recording).service.simulate(request(recording)))).isEqualTo(actual);
        ArgumentCaptor<PricingAuditLog> saved = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(harness.audit).save(saved.capture());
        PricingAuditLog audit = saved.getValue();
        assertThat(audit.getOutputSnapshot()).isEqualTo(actual);
        assertThat(audit.getExecutedAt()).isEqualTo(Instant.parse(recording.get("instant").asText()));
        when(harness.audit.findById(1L)).thenReturn(Optional.of(audit));
        PricingWaterfall explanation = new WaterfallExplainService(harness.audit, MAPPER)
                .explain(request(recording).getQuoteExternalId(), 1L);
        assertThat(MAPPER.writeValueAsBytes(explanation)).isEqualTo(MAPPER.writeValueAsBytes(first.getWaterfall()));
        verify(harness.ruleSets, times(2)).findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(
                RuleSetStatus.ACTIVE, LocalDate.of(2026, 1, 15));
        assertThat(first.getExecutionTimeMs()).isZero();
        return first;
    }

    private static PricingContext request(JsonNode recording) throws IOException {
        return MAPPER.treeToValue(recording.get("request"), PricingContext.class);
    }

    private record Harness(PricingExecutionService service, PricingAuditLogRepository audit, RuleSetRepository ruleSets) {}

    private static Harness harness(JsonNode recording) throws IOException {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("CUSTOMER-1")).thenReturn(Optional.of(Customer.builder()
                .externalId("CUSTOMER-1").name("Recorded Customer").churnScore(25).build()));
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("PRODUCT-1").productType(ProductType.SAAS_SEAT_NAMED).build()));
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("Recorded rules").build()));
        RuleRepository rules = mock(RuleRepository.class);
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(Rule.builder().id(1L).name("Recorded pricing models").priority(100).content(DRL).build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency(request(recording).getCurrency()).entries(Map.of("PRODUCT-1", ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(new java.math.BigDecimal(recording.get("listPrice").asText()))
                        .currency(request(recording).getCurrency()).build())).build());
        PricingAuditLogRepository audit = mock(PricingAuditLogRepository.class);
        PricingExecutionService service = new PricingExecutionService(customers, products, ruleSets, rules, books, audit,
                new PricingContextValidator(), new MetricsCalculator(AcvVersion.TERM_YEARS), MAPPER, ENGINE);
        service.setClock(Clock.fixed(Instant.parse(recording.get("instant").asText()), ZoneOffset.UTC));
        service.setRampEnabled(true);
        return new Harness(service, audit, ruleSets);
    }
}
