package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.*;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayOutcome;
import com.opencrm.pricing.execution.trace.*;
import com.opencrm.pricing.integration.pricebook.*;
import com.opencrm.pricing.managed.*;
import com.opencrm.pricing.pooling.*;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.PricingProcedureDto;
import com.opencrm.pricing.procedure.PricingProcedureService;
import com.opencrm.pricing.procedure.ProcedureStatus;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import com.opencrm.pricing.product.*;
import com.opencrm.pricing.ramp.migration.InMemoryMigrationCreditConsumptionLedger;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.*;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;

import static com.opencrm.pricing.execution.CalculationReplayService.ReplayMode.*;
import static com.opencrm.pricing.procedure.ProcedureStageType.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** DRG-1082: independent compatibility checks at the execution and historical replay boundaries. */
@Tag("unit")
class WaterfallTotalsCompatibilityTest {
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final CalculationTraceCodec CODEC = new CalculationTraceCodec(JSON);
    private static final DroolsRulesEngine ENGINE =
            new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler()));
    private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");

    private static final class Harness {
        final CustomerRepository customers = mock(CustomerRepository.class);
        final PricingProductRepository products = mock(PricingProductRepository.class);
        final PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        final RuleSetRepository sets = mock(RuleSetRepository.class);
        final RuleRepository rules = mock(RuleRepository.class);
        final PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
        final MigrationCreditConsumptionLedger credits = mock(MigrationCreditConsumptionLedger.class);
        final PricingExecutionService service;

        Harness(boolean optIn, AcvVersion acv) {
            service = new PricingExecutionService(customers, products, sets, rules, books, audits,
                    new PricingContextValidator(), new MetricsCalculator(acv), JSON, ENGINE);
            service.setMigrationCreditConsumptionLedger(credits);
            service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
            if (optIn) service.applyWaterfallTotalsVersion("v2");
        }

        PricingAuditLog savedAudit(int version) {
            var saved = ArgumentCaptor.forClass(PricingAuditLog.class);
            verify(audits).save(saved.capture());
            verifyNoMoreInteractions(audits);
            PricingAuditLog row = saved.getValue();
            assertThat(row.getTraceStatus()).isEqualTo(TraceStatus.CAPTURED);
            assertThat(CODEC.decode(row.getCalculationTrace()).traceVersion()).isEqualTo(version);
            return row;
        }

        CalculationReplayService replayService(PricingAuditLog row) {
            when(audits.findById(row.getId())).thenReturn(Optional.of(row));
            return new CalculationReplayService(audits, service, JSON);
        }
    }

    private static String fixtureText(String path) throws IOException {
        try (var stream = WaterfallTotalsCompatibilityTest.class.getResourceAsStream("/fixtures/pricing/" + path)) {
            assertThat(stream).as(path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record Golden(String path, JsonNode recording, JsonNode expected) {
        boolean scheduled() {
            return expected.path("lineResults").valueStream().anyMatch(line -> line.hasNonNull("pricedPeriods"));
        }

        BigDecimal extended() {
            return expected.required("lineResults").valueStream()
                    .map(line -> line.required("listPrice").decimalValue()
                            .multiply(line.required("quantity").decimalValue()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        boolean changed() {
            return extended().compareTo(expected.at("/waterfall/listPrice").decimalValue()) != 0;
        }
    }

    static Stream<Arguments> fixtureCases() throws Exception {
        var exact = CalculationTraceCodec.exactTreeReader(JSON);
        var fixtures = new ArrayList<Golden>();
        for (var recording : Stream.concat(DeterministicReplayGoldenMasterTest.recordings(),
                DeterministicReplayGoldenMasterTest.multiLineRecordings()).toList()) {
            String path = "replay/expected/" + recording.required("id").textValue() + ".json";
            fixtures.add(new Golden(path, recording, exact.readTree(fixtureText(path))));
        }
        for (String path : Stream.concat(PricingExecuteGoldenFixtureTest.executeFixtures().map(f -> "execute/" + f),
                Stream.of("execute/05-error-missing-customer.json", "acv-term-years/01-list-price-baseline.json"))
                .toList()) {
            JsonNode fixture = exact.readTree(fixtureText(path));
            fixtures.add(new Golden(path, fixture, fixture.required("expected")));
        }
        assertThat(fixtures).hasSize(107).extracting(Golden::path).doesNotHaveDuplicates();
        var validRows = fixtures.stream().filter(f -> !f.expected.has("errorCode")).toList();
        assertThat(validRows).hasSize(106);
        var scheduled = validRows.stream().filter(Golden::scheduled).toList();
        assertThat(scheduled).hasSize(31).filteredOn(Golden::changed).hasSize(28);
        var flat = validRows.stream().filter(f -> !f.scheduled()).toList();
        assertThat(flat).filteredOn(f -> !f.changed()).hasSize(7);
        var changed = flat.stream().filter(Golden::changed).toList();
        assertThat(changed).hasSize(68);
        assertThat(changed).filteredOn(f -> f.path.startsWith("replay/")).hasSize(63);
        assertThat(changed).filteredOn(f -> f.path.startsWith("execute/")).hasSize(4);
        assertThat(changed).filteredOn(f -> f.path.startsWith("acv-term-years/")).hasSize(1);
        assertThat(changed).filteredOn(f -> f.extended().stripTrailingZeros().scale() > 2).hasSize(21);
        return fixtures.stream().map(f -> Arguments.of(f.path, f));
    }

    @ParameterizedTest(name = "{0} default and opt-in")
    @MethodSource("fixtureCases")
    void pairedExecution(String path, Golden fixture) throws Exception {
        if (fixture.expected.has("errorCode")) {
            for (boolean optIn : List.of(false, true)) {
                var h = new Harness(optIn, AcvVersion.LEGACY);
                var request = JSON.treeToValue(fixture.recording.required("request"), PricingContext.class);
                assertThatThrownBy(() -> h.service.execute(request)).isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo("INVALID_CONTEXT");
                    assertThat(ex.getMessage()).contains(fixture.expected.required("messageContains").asText());
                });
                verifyNoInteractions(h.audits, h.books, h.credits);
            }
            return;
        }
        var baseline = runGolden(fixture, false);
        var optIn = runGolden(fixture, true);
        if (path.startsWith("replay/")) {
            assertThat(JSON.writeValueAsString(baseline)).isEqualTo(fixtureText(path).stripTrailing());
        } else {
            // These goldens project selected fields only. Keep both complete results for the comparison below.
            assertProjection(fixture.expected, exactTree(baseline));
        }
        if (path.endsWith("011-FLAT.json")) {
            assertThat(fixture.extended()).isEqualByComparingTo("0.045");
            assertThat(optIn.getWaterfall().getNetPrice()).isEqualByComparingTo("0.05");
        }
        if (path.endsWith("031-FLAT.json")) assertThat(fixture.extended()).isEqualByComparingTo("109.9989");
        var expected = exactTree(baseline);
        if (!fixture.scheduled() && fixture.changed()) {
            var total = DecimalNode.valueOf(fixture.extended());
            var waterfall = (ObjectNode) expected.required("waterfall");
            waterfall.set("listPrice", total);
            waterfall.set("basePrice", total);
            var aggregateSteps = waterfall.required("steps").valueStream()
                    .filter(step -> !step.hasNonNull("lineIndex") && !step.hasNonNull("productExternalId"))
                    .filter(step -> Set.of("LIST_PRICE", "BASE_PRICE").contains(step.required("stepType").textValue()))
                    .map(ObjectNode.class::cast).toList();
            assertThat(aggregateSteps).extracting(step -> step.required("stepType").textValue())
                    .containsExactly("LIST_PRICE", "BASE_PRICE");
            for (var step : aggregateSteps) {
                step.set("amount", total);
                step.set("runningTotal", total);
            }
        }
        assertThat(JSON.writeValueAsString(exactTree(optIn))).isEqualTo(JSON.writeValueAsString(expected));
    }

    private static ObjectNode exactTree(PricingResult result) throws IOException {
        ObjectNode tree = CalculationTraceCodec.exactTreeReader(JSON).readValue(JSON.writeValueAsBytes(result));
        tree.remove("executionTimeMs");
        return tree;
    }

    private static void assertProjection(JsonNode expected, JsonNode actual) {
        if (expected.isObject()) {
            expected.properties().forEach(field -> assertProjection(field.getValue(), actual.required(field.getKey())));
        } else if (expected.isArray()) {
            assertThat(actual.isArray()).isTrue();
            assertThat(actual.size()).isEqualTo(expected.size());
            for (int i = 0; i < expected.size(); i++) assertProjection(expected.get(i), actual.required(i));
        } else if (expected.isNumber()) {
            assertThat(actual.isNumber()).isTrue();
            assertThat(actual.decimalValue()).isEqualByComparingTo(expected.decimalValue());
        } else {
            assertThat(actual).isEqualTo(expected);
        }
    }

    private static PricingResult runGolden(Golden fixture, boolean optIn) throws Exception {
        JsonNode source = fixture.recording;
        var request = JSON.treeToValue(source.required("request"), PricingContext.class);
        var h = new Harness(optIn, fixture.path.startsWith("execute/") ? AcvVersion.LEGACY : AcvVersion.TERM_YEARS);
        if (fixture.path.startsWith("replay/")) {
            h.service.setRampEnabled(true);
            h.service.setClock(Clock.fixed(Instant.parse(source.required("instant").asText()), ZoneOffset.UTC));
            when(h.customers.findByExternalIdAndDeletedFalse("CUSTOMER-1")).thenReturn(Optional.of(
                    Customer.builder().externalId("CUSTOMER-1").name("Recorded Customer").churnScore(25).build()));
            when(h.products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                    .externalId("PRODUCT-1").productType(ProductType.SAAS_SEAT_NAMED).build()));
            when(h.sets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                    .thenReturn(List.of(RuleSet.builder().id(1L).name("Recorded rules").build()));
            when(h.rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                    .thenReturn(List.of(Rule.builder().id(1L).name("Recorded pricing models").priority(100)
                            .content(fixtureText("replay/recorded-rules.drl")).build()));
            when(h.books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                    .priceBookCurrency(request.getCurrency()).entries(Map.of("PRODUCT-1", ProductEntryResolveDto.builder()
                            .entryMatched(true).currency(request.getCurrency())
                            .listPrice(new BigDecimal(source.required("listPrice").asText())).build())).build());
        } else {
            JsonNode stubs = source.required("stubs");
            var customer = JSON.treeToValue(stubs.required("customer"), Customer.class);
            when(h.customers.findByExternalIdAndDeletedFalse(customer.getExternalId())).thenReturn(Optional.of(customer));
            var entries = new HashMap<String, ProductEntryResolveDto>();
            for (var entry : stubs.required("priceBookEntries").properties()) {
                entries.put(entry.getKey(), JSON.treeToValue(entry.getValue(), ProductEntryResolveDto.class));
            }
            when(h.books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                    .priceBookId(1L).priceBookCurrency("USD").entries(entries).build());
        }
        var result = h.service.execute(request);
        var row = h.savedAudit(optIn && !fixture.scheduled() ? 2 : 1);
        assertThat(row.getOutputSnapshot()).isEqualTo(JSON.writeValueAsString(result));
        verifyNoInteractions(h.credits);
        return result;
    }

    private static Harness serviceForQuote(int live) {
        var h = new Harness(live == 2, AcvVersion.LEGACY);
        when(h.customers.findByExternalIdAndDeletedFalse("SYNTHETIC-1")).thenReturn(Optional.of(
                Customer.builder().externalId("SYNTHETIC-1").name("Synthetic example").churnScore(25).build()));
        when(h.products.findByExternalIdInAndDeletedFalse(any())).thenReturn(Stream.of("SEAT-A", "SEAT-B")
                .<PricingProduct>map(id -> PricingProduct.builder().externalId(id)
                        .productType(ProductType.SAAS_SEAT_NAMED).currency("USD").build()).toList());
        var entries = new LinkedHashMap<String, ProductEntryResolveDto>();
        entries.put("SEAT-A", ProductEntryResolveDto.builder().entryMatched(true)
                .currency("USD").listPrice(new BigDecimal("250.00")).build());
        entries.put("SEAT-B", ProductEntryResolveDto.builder().entryMatched(true)
                .currency("USD").listPrice(new BigDecimal("80.00")).build());
        when(h.books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .entries(entries).priceBookCurrency("USD").build());
        return h;
    }

    private static PricingAuditLog storedAudit(int version) throws Exception {
        PricingAuditLog row = HistoricalWaterfallReplayTest.loadFrozenAudit();
        if (version == 2) {
            var writer = serviceForQuote(2);
            writer.service.execute(JSON.readValue(row.getInputSnapshot(), PricingContext.class));
            var captured = writer.savedAudit(2);
            assertThat(captured.getInputSnapshot()).isEqualTo(row.getInputSnapshot());
            captured.setId(2082L);
            row = captured;
            verifyNoInteractions(writer.credits);
        }
        var trace = CODEC.decode(row.getCalculationTrace());
        assertThat(trace.traceVersion()).isEqualTo(version);
        assertThat(trace.pricedAt()).isEqualTo(NOW);
        var waterfall = trace.result().getWaterfall();
        String expectedTotal = version == 1 ? "330.00" : "740.00";
        assertThat(waterfall.getListPrice()).isEqualByComparingTo(expectedTotal);
        assertThat(waterfall.getBasePrice()).isEqualByComparingTo(expectedTotal);
        assertThat(waterfall.getNetPrice()).isEqualByComparingTo("740.00");
        return row;
    }

    @ParameterizedTest(name = "stored v{0}, live v{1}, {2}")
    @CsvSource({"1,1,legacy", "1,1,pinned", "1,2,legacy", "1,2,pinned",
            "2,1,legacy", "2,1,pinned", "2,2,legacy", "2,2,pinned"})
    void historicalRoutesPinStoredVersion(int stored, int live, String route) throws Exception {
        var row = storedAudit(stored);
        var h = serviceForQuote(live);
        h.service.setClock(Clock.fixed(NOW.plus(Duration.ofDays(120)), ZoneOffset.UTC));
        var replay = h.replayService(row);
        byte[] original = row.getCalculationTrace().clone();
        if (route.equals("legacy")) {
            var report = replay.replay(row.getId());
            assertThat(report.outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
            assertThat(report.elementsCompared()).isEqualTo(10);
            assertThat(report.differences()).isEmpty();
        } else {
            var report = replay.replay(row.getId(), PINNED_VERSION_REEVALUATION);
            assertThat(report.outcome()).isEqualTo(ReplayOutcome.MATCH);
            assertThat(report.elementsCompared()).isEqualTo(10);
            assertThat(report.differences()).isEmpty();
            assertThat(report.missingHistoricalInputs()).isEmpty();
            assertThat(report.sha256Verified()).isTrue();
        }
        assertThat(row.getCalculationTrace()).isEqualTo(original);
        verify(h.customers).findByExternalIdAndDeletedFalse("SYNTHETIC-1");
        verify(h.audits).findById(row.getId());
        verifyNoMoreInteractions(h.audits);
        verifyNoInteractions(h.books, h.credits);
    }

    @ParameterizedTest(name = "evidence v{0}, current v{1}")
    @CsvSource({"1,1", "1,2", "2,1", "2,2"})
    void storedEvidenceAndCurrentCatalog(int stored, int live) throws Exception {
        var row = storedAudit(stored);
        var h = serviceForQuote(live);
        var replay = h.replayService(row);
        byte[] original = row.getCalculationTrace().clone();
        var evidence = replay.replay(row.getId(), STORED_EVIDENCE);
        assertThat(evidence.outcome()).isEqualTo(ReplayOutcome.MATCH);
        assertThat(evidence.sha256Verified()).isTrue();
        verifyNoInteractions(h.customers, h.products, h.books, h.credits, h.sets);
        var current = replay.replay(row.getId(), CURRENT_CATALOG_COMPARISON);
        assertThat(current.outcome()).isEqualTo(stored == live ? ReplayOutcome.MATCH : ReplayOutcome.MISMATCH);
        assertThat(current.differences()).extracting(CalculationReplayResult.ElementDifference::element)
                .containsExactlyElementsOf(stored == live ? List.of()
                        : List.of("waterfall.steps[0]", "waterfall.steps[1]", "waterfall"));
        verify(h.books).resolveBatch(any(), any());
        verify(h.audits, times(2)).findById(row.getId());
        verifyNoMoreInteractions(h.audits);
        verifyNoInteractions(h.credits);
        assertThat(row.getCalculationTrace()).isEqualTo(original);
    }

    private static void assertRejected(ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, error -> {
            assertThat(error.getStatus().value()).isEqualTo(422);
            assertThat(error.getErrorCode()).isEqualTo(code);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 3, Integer.MAX_VALUE})
    void invalidVersionsFailBeforePricing(int version) throws Exception {
        var row = storedAudit(1);
        var t = CODEC.decode(row.getCalculationTrace());
        var encoded = CODEC.encode(new CalculationTrace(version, t.configHash(), t.priceBookVersion(),
                t.procedureVersion(), t.pricedAt(), t.zone(), t.context(), t.priceBook(), t.contractedPrices(), t.result()));
        row.setCalculationTrace(encoded.bytes());
        row.setTraceSha256(encoded.sha256());
        row.setTraceUncompressedBytes(encoded.uncompressedBytes());
        var h = serviceForQuote(2);
        var replay = h.replayService(row);
        assertThat(replay.replay(row.getId(), STORED_EVIDENCE).sha256Verified()).isTrue();
        assertRejected(() -> replay.replay(row.getId()), "TRACE_NOT_REPLAYABLE");
        assertRejected(() -> replay.replay(row.getId(), PINNED_VERSION_REEVALUATION), "TRACE_NOT_REPLAYABLE");
        row.setTraceSha256("0".repeat(64));
        assertRejected(() -> replay.replay(row.getId()), "TRACE_INTEGRITY_MISMATCH");
        assertRejected(() -> replay.replay(row.getId(), PINNED_VERSION_REEVALUATION), "TRACE_INTEGRITY_MISMATCH");
        verify(h.audits, times(5)).findById(row.getId());
        verifyNoMoreInteractions(h.audits);
        verifyNoInteractions(h.customers, h.products, h.books, h.credits, h.sets, h.rules);
    }

    @Test
    void evidencePrecedence() throws Exception {
        var row = storedAudit(2);
        var h = serviceForQuote(1);
        var replay = h.replayService(row);
        row.setCalculationTrace(null);
        assertRejected(() -> replay.replay(row.getId()), "TRACE_NOT_CAPTURED");
        var pinned = replay.replay(row.getId(), PINNED_VERSION_REEVALUATION);
        assertThat(pinned.outcome()).isEqualTo(ReplayOutcome.INCOMPLETE_EVIDENCE);
        assertThat(pinned.missingHistoricalInputs()).containsExactly("CALCULATION_TRACE_BODY");
        verify(h.audits, times(2)).findById(row.getId());
        verifyNoMoreInteractions(h.audits);
        verifyNoInteractions(h.customers, h.products, h.books, h.credits, h.sets, h.rules);
    }

    @Test
    void roleVisibilityAndRuleDrift() throws Exception {
        var row = storedAudit(2);
        var h = serviceForQuote(1);
        var replay = h.replayService(row);
        authenticate("CPQ.User");
        var sales = replay.replay(row.getId(), PINNED_VERSION_REEVALUATION);
        assertThat(sales.costRedacted()).isTrue();
        assertThat(sales.storedResult().at("/financialMetrics/estimatedMarginPct").isMissingNode()).isTrue();
        authenticate("Admin");
        var admin = replay.replay(row.getId(), PINNED_VERSION_REEVALUATION);
        assertThat(admin.costRedacted()).isFalse();
        assertThat(admin.storedResult().at("/financialMetrics/estimatedMarginPct").decimalValue())
                .isEqualByComparingTo("40");
        when(h.sets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(99L).name("Changed procedure").build()));
        var changed = replay.replay(row.getId(), PINNED_VERSION_REEVALUATION);
        assertThat(changed.outcome()).isEqualTo(ReplayOutcome.INCOMPLETE_EVIDENCE);
        assertThat(changed.missingHistoricalInputs()).containsExactly("PINNED_RULE_ARTIFACT_SNAPSHOT_DRIFT");
        verify(h.audits, times(3)).findById(row.getId());
        verifyNoMoreInteractions(h.audits);
        verifyNoInteractions(h.books, h.credits);
    }

    private static void authenticate(String role) {
        var jwt = Jwt.withTokenValue("synthetic").header("alg", "none").subject("actor").claim("tid", "tenant");
        if ("Internal.Invoke".equals(role)) jwt.claim("azp", "quote-app");
        else jwt.claim("oid", "actor").claim("scp", "api.access");
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt.build(),
                List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor(role)))));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest(name = "{0} stays on v1")
    @ValueSource(strings = {"managed", "pooled", "hybrid settlement"})
    void independentControls(String shape) throws Exception {
        assertThat(compareExcluded(shape, true)).isEqualTo(compareExcluded(shape, false));
    }

    private static String compareExcluded(String shape, boolean optIn) throws Exception {
        var h = new Harness(optIn, AcvVersion.TERM_YEARS);
        var result = switch (shape) {
            case "managed" -> managedControl(h);
            case "pooled" -> poolingControl(h);
            case "hybrid settlement" -> settlementEffects(h);
            default -> throw new IllegalArgumentException(shape);
        };
        h.savedAudit(1);
        verifyNoInteractions(h.credits);
        return JSON.writeValueAsString(exactTree(result));
    }

    private static PricingContext quoteContext(Harness h, PricingLineRequest... lines) {
        when(h.customers.findByExternalIdAndDeletedFalse("buyer")).thenReturn(Optional.of(
                Customer.builder().externalId("buyer").region(CustomerRegion.NA).segment(CustomerSegment.SMB).build()));
        return PricingContext.builder().customerExternalId("buyer").quoteExternalId("quote")
                .currency("USD").region("NA").subscriptionType("NEW").durationInMonths(12)
                .lineItems(List.of(lines)).build();
    }

    private static PricingResult managedControl(Harness h) {
        var date = LocalDate.ofInstant(NOW, ZoneOffset.UTC);
        var line = PricingLineRequest.builder().productExternalId("SEAT").lineItemType("SAAS_SEAT_NAMED")
                .quantity(500).listPriceOverride(new BigDecimal("100.00")).build();
        var quote = quoteContext(h, line);
        when(h.books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder().entries(Map.of()).build());
        var registry = mock(PolicyRegistry.class);
        var compiler = new PolicyCompiler(new CurrencyRounding(RoundingMode.HALF_UP));
        var policy = new PolicyDefinition("SEATS", "Seats", date, date.plusYears(1), "NA", "SMB", "NEW",
                List.of(new Decision("VOLUME", "Volume", 10, "DISC_VOLUME_NAMED_SEAT", "SAAS_SEAT_NAMED",
                        12, List.of(new Tier(500, "PERCENT_OFF", BigDecimal.TEN)), null, null, "EXCLUSIVE", null)));
        var revision = new PolicyRevision(23L, 7, "PUBLISHED", policy, compiler.digest(policy), "author", null, List.of());
        when(registry.resolve(date, "NA", "SMB", "NEW")).thenReturn(Optional.of(revision));
        h.service.setManagedPolicy(registry, compiler);
        h.service.setLineRulesEnabled(true);
        var result = h.service.execute(quote);
        assertThat(result.getLineResults().getFirst().getMetadata()).containsEntry("policyVersion", 7);
        assertThat(result.getWaterfall().getListPrice()).isEqualByComparingTo("50000");
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("45000");
        return result;
    }

    private static PricingResult poolingControl(Harness h) {
        authenticate("Internal.Invoke");
        var date = LocalDate.ofInstant(NOW, ZoneOffset.UTC);
        var properties = new PoolingProperties();
        properties.setEnabled(true);
        properties.setQuoteClientId("quote-app");
        properties.setSchedules(List.of(PoolSchedule.builder().tenantId("tenant").account("buyer").channel("DIRECT")
                .currency("USD").region("NA").version("pool-v1").scope(PoolSchedule.Scope.QUOTE)
                .procedureKey("standard").procedureVersion(3).unit("SEAT")
                .qualifiers(Set.of(ProductCategory.SUBSCRIPTION)).recipients(Set.of(ProductCategory.SUBSCRIPTION))
                .tiers(List.of(new VolumeTier("T100", 100, new BigDecimal(".10"))))
                .ceiling(new BigDecimal(".25")).minimumMargin(new BigDecimal(".15")).build()));
        var procedures = mock(PricingProcedureService.class);
        when(procedures.get("standard", 3)).thenReturn(new PricingProcedureDto(1L, "uuid", "standard", 3, "standard",
                List.of(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE),
                ProcedureStatus.RELEASED, NOW));
        var costs = mock(CostBasisLookup.class);
        when(costs.find("SEAT", date, date)).thenReturn(Optional.of(
                new UnitCost("SEAT", "SEAT", new BigDecimal("5"), "USD", date, 1, Map.of())));
        when(h.products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("SEAT").unitOfMeasure("SEAT").category(ProductCategory.SUBSCRIPTION).build()));
        when(h.books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(7L).priceBookCurrency("USD").entries(Map.of("SEAT", ProductEntryResolveDto.builder()
                        .entryMatched(true).currency("USD").listPrice(BigDecimal.TEN).build())).build());
        h.service.setQuantityPooling(new QuantityPooling(properties, procedures, mock(ContractedPriceLookup.class),
                costs, new WaterfallExecutor()));
        var first = pooledLine("first", 65, date);
        var second = pooledLine("second", 40, date);
        var quote = quoteContext(h, first, second);
        quote.setPricingDate(date);
        quote.setTermStartDate(date);
        var result = h.service.execute(quote);
        assertThat(result.getLineResults()).hasSize(2).allSatisfy(line -> assertThat(line.getPool()).isNotNull());
        assertThat(result.getWaterfall().getListPrice()).isEqualByComparingTo("1050");
        assertThat(result.getWaterfall().getNetPrice()).isEqualByComparingTo("945");
        second.setPool(null);
        assertThatThrownBy(() -> h.service.execute(quote)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND"));
        return result;
    }

    private static PricingLineRequest pooledLine(String id, int quantity, LocalDate date) {
        return PricingLineRequest.builder().productExternalId("SEAT").quantity(quantity)
                .pool(new PoolLine(id, "pool-v1", "DIRECT", "bundle", "group", "SEAT", date, date.plusMonths(2)))
                .build();
    }

    private static PricingResult settlementEffects(Harness h) throws Exception {
        var ledger = new InMemoryMigrationCreditConsumptionLedger(Clock.fixed(NOW, ZoneOffset.UTC));
        h.service.setMigrationCreditConsumptionLedger(ledger);
        h.service.setRampEnabled(true);
        var products = JSON.readValue(fixtureText("ramp/migration/authoritative-products.json"), PricingProduct[].class);
        when(h.products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(products));
        var entries = new LinkedHashMap<String, ProductEntryResolveDto>();
        for (var product : products) {
            entries.put(product.getExternalId(), ProductEntryResolveDto.builder().entryMatched(true)
                    .listPrice(product.getListPrice()).currency(product.getCurrency()).build());
        }
        when(h.books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .entries(entries).priceBookCurrency("USD").build());
        JsonNode request = JSON.readTree(fixtureText("ramp/migration/request.json"));
        ((ObjectNode) request.at("/lineItems/0/metadata/hybridMigration")).put("creditRef", "credit-1082")
                .put("sourceContractId", "old").put("targetContractId", "new");
        String id = request.required("customerExternalId").textValue();
        when(h.customers.findByExternalIdAndDeletedFalse(id)).thenReturn(Optional.of(
                Customer.builder().externalId(id).region(CustomerRegion.NA).name("Synthetic customer").build()));
        authenticate("CPQ.User");
        h.service.simulate(JSON.treeToValue(request, PricingContext.class));
        assertThatThrownBy(() -> h.service.executeAndSettleMigrationCredits(JSON.treeToValue(request, PricingContext.class)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getErrorCode())
                        .isEqualTo(MigrationCreditConsumptionLedger.ERR_SETTLEMENT_FORBIDDEN));
        verifyNoInteractions(h.audits);
        assertThat(ledger.size()).isZero();
        authenticate("Admin");
        var result = h.service.executeAndSettleMigrationCredits(JSON.treeToValue(request, PricingContext.class));
        assertThat(ledger.findConsumption("tenant", "credit-1082")).hasValueSatisfying(claim ->
                assertThat(claim.consumedAmount()).isEqualByComparingTo("3000.00"));
        assertThatThrownBy(() -> h.service.executeAndSettleMigrationCredits(JSON.treeToValue(request, PricingContext.class)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getErrorCode())
                        .isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED));
        assertThat(ledger.size()).isOne();
        return result;
    }
}
