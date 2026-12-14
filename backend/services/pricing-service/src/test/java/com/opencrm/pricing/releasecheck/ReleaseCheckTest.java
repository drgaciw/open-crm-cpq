package com.opencrm.pricing.releasecheck;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.*;
import com.opencrm.pricing.execution.margin.CostBasisMarginEvaluator;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.ratetier.RateTierEvaluator.TierSpec;
import com.opencrm.pricing.ratetier.RateTierModel;
import com.opencrm.pricing.releasecheck.ReleasePlan.*;
import com.opencrm.pricing.releasecheck.ReleaseReport.*;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReleaseCheckTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 12);
    private static final JwtAuthenticationToken ADMIN = token("t", "author", "Admin");
    private static final JwtAuthenticationToken REVIEWER = token("t", "finance", "CFO");
    private static final JwtAuthenticationToken SALES = token("t", "seller", "CPQ.User");
    private final PricingExecutionService bulk = mock(PricingExecutionService.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final ReleaseRunStore store = new FixtureStore();
    private final List<PricingContext> submitted = new ArrayList<>();
    private ReleaseCheckService service;
    private boolean failFirst;
    private boolean drift;
    private boolean acceptMissing;

    @BeforeEach
    void setup() {
        service = new ReleaseCheckService(new ReleaseCheckProperties(true, "t", true), bulk, json, store);
        // Exercise Pricing's real ordered batch and failure isolation, with no live catalog or rules.
        doCallRealMethod().when(bulk).simulateBulk(anyList());
        doCallRealMethod().when(bulk).simulateBulk(anyList(), isNull(), eq(Map.of()));
        when(bulk.simulate(any(PricingContext.class), isNull(), eq(Map.of()))).thenAnswer(call -> {
            PricingContext context = call.getArgument(0);
            submitted.add(context);
            if (failFirst && submitted.size() == 1) throw new BusinessException("Fixture failure", "FAILED");
            var item = context.getLineItems().getFirst();
            if (item.getQuantity() == null) {
                if (!acceptMissing) throw new BusinessException("Quantity required", "INVALID_CONTEXT");
                return PricingResult.builder().success(true).build();
            }
            var total = item.getListPriceOverride().multiply(BigDecimal.valueOf(item.getQuantity()));
            return PricingResult.builder().success(true).approvalState("APPROVED")
                    .lineResults(List.of(PricingLineResult.builder().productExternalId(item.getProductExternalId())
                            .quantity(item.getQuantity()).finalPrice(drift ? BigDecimal.ONE : total).build()))
                    .build();
        });
    }

    @Test
    void n1ac1_volumeCliffIsNotTheBaselineDelta_andGraduatedHasNoCliff() {
        Terms graduated = tier(RateTierModel.GRADUATED);
        Terms volume = tier(RateTierModel.VOLUME);
        var report = run(line(graduated, volume));
        var cliff = report.currencies().get("USD").stream()
                .filter(row -> row.drop() != null).findFirst().orElseThrow();
        assertThat(cliff.quantity()).isEqualByComparingTo("1001");
        assertThat(cliff.candidate().tier()).isEqualTo(2);
        assertThat(cliff.population()).isEqualTo("enterprise");
        assertThat(cliff.baseline().net()).isEqualByComparingTo("100.08");
        assertThat(cliff.candidate().net()).isEqualByComparingTo("80.08");
        assertThat(cliff.change()).isEqualByComparingTo("-20.00");
        assertThat(cliff.drop().previousNet()).isEqualByComparingTo("100.00");
        assertThat(cliff.drop().amount()).isEqualByComparingTo("19.92");
        assertThat(report.hold()).isTrue();
        var safe = run(line(graduated, graduated));
        assertThat(safe.hold()).isFalse();
        assertThat(safe.currencies().get("USD")).allMatch(row -> row.drop() == null);
    }

    @Test
    void n1ac2_reviewRequiresIndependentAuthorityReasonAndExactRun_evenSameVersionEditInvalidates() {
        var line = line(flat("100"), flat("90"));
        var r = run(line);
        var decision = new Review(r.digest(), "Approved launch discount");
        assertThatThrownBy(() -> service.review(SALES, r.runId(), decision)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.review(ADMIN, r.runId(), decision)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.review(REVIEWER, r.runId(), new Review(r.digest(), " ")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.review(REVIEWER, r.runId(), new Review("other", "ok")))
                .isInstanceOf(BusinessException.class);
        var verdict = service.review(REVIEWER, r.runId(), decision);
        assertThat(verdict.hold()).isFalse();
        assertThat(verdict.reviewer()).isEqualTo("finance");
        assertThat(verdict.candidateVersion()).isEqualTo("v2");
        assertThat(verdict.runId()).isEqualTo(r.runId());
        var edited = run(line.toBuilder().candidate(flat("89")).build());
        assertThat(edited.digest()).isNotEqualTo(r.digest());
        assertThat(edited.hold()).isTrue();
        assertThat(service.read(ADMIN, r.runId()).hold()).isTrue();
        assertThatThrownBy(() -> service.review(REVIEWER, r.runId(), decision)).isInstanceOf(BusinessException.class);
    }

    @Test
    void pendingFromRealBulkMarginGovernanceRequiresReviewEvenWhenBothSidesArePending() {
        var customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("account"))
                .thenReturn(Optional.of(Customer.builder().externalId("account").build()));
        var books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(eq("US"), anyList())).thenReturn(ResolveBatchResponse.builder().entries(Map.of()).build());
        var pricing = new PricingExecutionService(customers, mock(PricingProductRepository.class),
                mock(RuleSetRepository.class), mock(RuleRepository.class), books, mock(PricingAuditLogRepository.class),
                new PricingContextValidator(), new MetricsCalculator(), new com.fasterxml.jackson.databind.ObjectMapper(),
                mock(DroolsRulesEngine.class));
        // An absent active cost routes to Deal Desk through MarginStage, without stubbing approval state.
        pricing.setMarginConfiguration(MarginSource.COST_BASIS, new CostBasisMarginEvaluator(mock(CostBasisLookup.class)));
        service = new ReleaseCheckService(new ReleaseCheckProperties(true, "t", true), pricing, json, store);
        var result = run(line(flat("100"), flat("100")));
        assertThat(result.failed()).isEmpty();
        assertThat(primary(result).candidate().approvals()).contains("PENDING", "DEAL_DESK");
        assertThat(primary(result).approvalsChanged()).isFalse();
        assertThat(result.hold()).isTrue();
        assertThat(primary(result).risk()).isEqualTo("REVIEW");
        var reviewed = service.review(REVIEWER, result.runId(), new Review(result.digest(), "Routing verified"));
        assertThat(reviewed.hold()).isFalse();
        assertThat(primary(reviewed).candidate().approvals()).contains("PENDING", "DEAL_DESK");
        assertThat(service.draft(ADMIN, result.runId(), new Fixture(result.runId(), result.digest(), "v2",
                primary(result).caseId(), Outcome.SELECTED))).isEmpty();
        var floor = run(line(flat("100"), flat("1")));
        assertThat(primary(floor).risk()).isEqualTo("BLOCKED");
        assertThatThrownBy(() -> service.review(REVIEWER, floor.runId(), new Review(floor.digest(), "override")))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(bulk); // Neither run used the APPROVED fixture.
    }

    @Test
    void reviewAttributionVisibleToEveryReaderButCostsRemainRestricted() {
        var result = run(line(flat("100"), flat("90")));
        service.review(REVIEWER, result.runId(), new Review(result.digest(), "Intentional repricing"));
        for (var role : List.of("CPQ.User", "SalesVP", "DealDesk", "CFO", "Admin")) {
            var reader = token("t", "reader", role);
            for (var report : List.of(service.read(reader, result.runId()), service.replay(reader, result.runId()))) {
                assertThat(report.reviewer()).isEqualTo("finance");
                assertThat(report.reason()).isEqualTo("Intentional repricing");
                assertThat(primary(report).marginChange() != null).isEqualTo(List.of("CFO", "Admin").contains(role));
            }
        }
    }

    @Test
    void ac3_evidenceAndVerdictSurviveMoreThan32RunsAndServiceRestart() {
        var result = run(line(flat("100"), flat("90")));
        var verdict = service.review(REVIEWER, result.runId(), new Review(result.digest(), "Reviewed"));
        for (int i = 0; i < 33; i++) {
            service.run(ADMIN, new ReleasePlan("other", "old", "new", false, List.of(line(flat("80"), flat("80")))));
        }
        assertThat(service.read(ADMIN, result.runId())).isEqualTo(verdict);
        var restarted = new ReleaseCheckService(new ReleaseCheckProperties(true, "t", true), bulk, json, store);
        clearInvocations(bulk);
        assertThat(restarted.read(ADMIN, result.runId())).isEqualTo(verdict);
        assertThat(restarted.replay(ADMIN, result.runId())).isEqualTo(verdict);
        verifyNoInteractions(bulk);
    }

    @Test
    void n1ac2_failedSkippedAndMissingAreDistinctAndNeverWaivedByReview() {
        failFirst = true;
        var missing = line(flat("1"), flat("1").toBuilder().list(null).build()).toBuilder().period("p2").build();
        var r = run(line(flat("2"), flat("1")), missing);
        assertThat(r.failed()).extracting(problem -> problem.code()).contains("BULK_FAILED", "MISSING_PRICE");
        assertThat(r.skipped()).extracting(problem -> problem.code()).contains("PROMOTIONS_DISABLED");
        assertThat(r.hold()).isTrue();
        assertThatThrownBy(() -> service.review(REVIEWER, r.runId(), new Review(r.digest(), "ignore")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void n1ac3_pairsSameDateByCurrencyAndShowsApprovalChange_withoutExecution() {
        var euro = line(flat("80"), flat("85")).toBuilder().currency("EUR").period("p2").build();
        var r = run(line(flat("100"), discount(flat("100"), "seller", "30")), euro);
        assertThat(r.currencies()).containsOnlyKeys("USD", "EUR");
        var row = primary(r);
        assertThat(row.baseline().net()).isEqualByComparingTo("100");
        assertThat(row.change()).isEqualByComparingTo("-30");
        assertThat(row.approvalsChanged()).isTrue();
        assertThat(row.candidate().approvals()).contains("CEILING");
        assertThat(r.currencies().get("EUR").getFirst().change()).isEqualByComparingTo("5");
        assertThat(submitted).isNotEmpty().allMatch(c -> c.getPricingDate().equals(DATE));
        verify(bulk).simulateBulk(anyList());
        verify(bulk).simulateBulk(anyList(), isNull(), eq(Map.of()));
        verify(bulk, times(submitted.size())).simulate(any(PricingContext.class), isNull(), eq(Map.of()));
        verifyNoMoreInteractions(bulk);
    }

    @Test
    @DisplayName("T24: probe step and day neighbours, excluding promotion expiry under DRG-1022")
    void t24_neighboursUseSupportedStepAndDayAndPromotionsAreConditional() {
        var terms = tier(RateTierModel.GRADUATED).toBuilder().packSize(d("5"))
                .effectiveFrom(DATE.minusDays(10)).lock(new Lock(DATE.plusDays(10), d("10")))
                .promotion(new Promotion(DATE.plusDays(20), d("5"))).build();
        var input = line(terms, terms).toBuilder().step(d("0.25")).build();
        var report = run(input);
        var rows = report.currencies().get("USD");
        assertThat(rows).extracting(item -> item.quantity()).map(amount -> amount.doubleValue())
                .contains(0.0, 4.75, 5.0, 5.25, 999.75, 1000.0, 1000.25);
        assertThat(rows).extracting(item -> item.date()).contains(DATE.minusDays(10), DATE.minusDays(9),
                DATE.plusDays(9), DATE.plusDays(10), DATE.plusDays(11)).doesNotContain(DATE.plusDays(20));
        assertThat(report.skipped()).anyMatch(p -> p.date().equals(DATE.minusDays(11)));
    }

    @Test
    void drg1022_requestCannotEnablePromotionPricingOrExpiryProbes() {
        var promo = flat("100").toBuilder().promotion(new Promotion(DATE.plusDays(20), d("50"))).build();
        var input = line(flat("100"), promo);
        var off = run(input);
        var requested = service.run(ADMIN, new ReleasePlan("book", "v1", "v2", true, List.of(input)));
        assertThat(primary(requested).candidate().net()).isEqualByComparingTo("100");
        assertThat(requested.currencies()).isEqualTo(off.currencies());
        assertThat(requested.digest()).isEqualTo(off.digest());
        assertThat(requested.skipped()).extracting(problem -> problem.code()).contains("PROMOTIONS_DISABLED");
        assertThat(service.replay(ADMIN, requested.runId())).isEqualTo(requested);
    }

    @Test
    void t24_missingInputProbeDetectsFailOpenAndFlatChargesRetainUnits() {
        acceptMissing = true;
        var input = line(flat("100"), agreement("FINAL")).toBuilder().quantity(d("120")).build();
        var r = run(input);
        assertThat(r.failed()).extracting(problem -> problem.code()).contains("MISSING_INPUT_ACCEPTED");
        assertThat(submitted.getFirst().getLineItems().getFirst().getQuantity()).isEqualTo(120);
        assertThat(r.hold()).isTrue();
    }

    @Test
    void t23_reportsRiskAndFinanceOnlyMarginChange() {
        var report = run(line(flat("100"), flat("90")));
        assertThat(json.writeValueAsString(primary(report))).contains("\"marginChange\":-10", "\"risk\":\"REVIEW\"");
        assertThat(json.writeValueAsString(primary(service.read(SALES, report.runId()))))
                .contains("\"risk\":\"REVIEW\"").doesNotContain("marginChange");
    }

    @Test
    void t18_exclusiveWinnerIsStableAndBaseRejectsUnlistedRules() {
        var rules = List.of(new Adjustment("volume", 2, "g", "DISCOUNT", d("8")),
                new Adjustment("seller", 2, "g", "DISCOUNT", d("10")), reduction("other", 4, "50"));
        var candidate = agreement("BASE").toBuilder().rules(rules).build();
        var report = run(line(flat("100"), candidate));
        var price = primary(report).candidate();
        assertThat(price.net()).isEqualByComparingTo("72");
        assertThat(price.applied()).containsExactly("seller");
        assertThat(price.rejected()).contains("volume:EXCLUSIVE_GROUP", "other:AGREEMENT_PROTECTED");
        assertThat(report.currencies().get("USD")).anyMatch(row -> row.quantity().signum() == 0
                && row.candidate().discretionaryPct() == null && row.candidate().erosionPct() == null);
    }

    @Test
    void t16_agedRateWithoutExceptionAndExpiredRateAreDifferentFailures() {
        var aged = new Fx("v1", d("100"), d("1.2"), DATE, DATE, true, true, false);
        var expired = new Fx("v1", d("100"), d("1.2"), DATE.minusDays(3), DATE.minusDays(1), true, true, true);
        assertThat(run(line(flat("100"), flat("80").toBuilder().list(null).fx(aged).build())).failed())
                .extracting(problem -> problem.code()).contains("FX_AGED");
        assertThat(run(line(flat("100"), flat("80").toBuilder().list(null).fx(expired).build())).failed())
                .extracting(problem -> problem.code()).contains("FX_NOT_COVERED");
    }

    @Test
    void a62_anIdenticalNewRevisionStillRejectsTheOldFixture() {
        var input = line(flat("100"), flat("90"));
        var first = run(input);
        var fixture = new Fixture(first.runId(), first.digest(), "v2", primary(first).caseId(), Outcome.SELECTED);
        var second = run(input);
        assertThat(service.draft(SALES, second.runId(), fixture)).isEmpty();
    }

    @Test
    void t24_equivalentBundleMismatchAndBulkDriftHold() {
        var a = line(flat("90"), flat("90")).toBuilder().bundleGroup("bundle").build();
        var b = a.toBuilder().lineId("B").candidate(flat("100")).build();
        assertThat(run(a, b).failed()).extracting(problem -> problem.code()).contains("BUNDLE_MISMATCH");
        drift = true;
        assertThat(run(a).failed()).extracting(problem -> problem.code()).contains("BULK_DRIFT");
    }

    @Test
    void a61_t18_t19_floorUsesUnroundedEconomicsAndGuidanceIsIndependent() {
        var terms = discount(agreement("BASE"), "seller", "10").toBuilder()
                .policy(new Policy("finance-v1", d("55"), "ERP", d("25"), d("30"), d("20"), "HIGH")).build();
        var r = run(line(flat("100"), terms));
        var price = primary(r).candidate();
        assertThat(price.net()).isEqualByComparingTo("72");
        assertThat(price.erosionPct()).isEqualByComparingTo("28");
        assertThat(price.discretionaryPct()).isEqualByComparingTo("10");
        assertThat(price.margin().minimumNet()).isEqualByComparingTo("73.34");
        assertThat(price.margin().guidanceConfidence()).isEqualTo("HIGH");
        assertThat(price.permitted()).isFalse();
        assertThat(r.hold()).isTrue();
        assertThatThrownBy(() -> service.review(REVIEWER, r.runId(), new Review(r.digest(), "recommend")))
                .isInstanceOf(BusinessException.class);
        var low = line(flat("100"), flat("73.33").toBuilder().policy(terms.policy()).build());
        var high = low.toBuilder().period("p2").candidate(flat("73.34").toBuilder().policy(terms.policy()).build()).build();
        var periods = run(low, high);
        assertThat(primary(periods).candidate().permitted()).isFalse();
        var above = periods.currencies().get("USD").stream().filter(row -> row.period().equals("p2")).findFirst().orElseThrow();
        assertThat(above.candidate().permitted()).isTrue();
        assertThat(above.candidate().approvals()).contains("DEAL_DESK");
        assertThat(periods.hold()).isTrue();
    }

    @Test
    void a62_timeoutReplayAndDraftNeverChangePriceApprovalsGuaranteeOrHold() {
        var r = run(line(flat("100"), flat("90")));
        assertThat(service.draft(SALES, r.runId(), null)).isEmpty();
        var timeout = new Fixture(r.runId(), r.digest(), "v2", primary(r).caseId(), Outcome.TIMEOUT);
        assertThat(service.draft(SALES, r.runId(), timeout)).isEmpty();
        var advice = new Fixture(r.runId(), r.digest(), "v2", primary(r).caseId(), Outcome.SELECTED);
        var draft = service.draft(SALES, r.runId(), advice).orElseThrow();
        assertThat(draft.status()).isEqualTo("DRAFT");
        assertThat(draft.price().margin()).isNull();
        assertThat(draft.price().net()).isEqualByComparingTo("90");
        assertThat(service.read(ADMIN, r.runId())).isEqualTo(r);
        var next = run(line(flat("100"), flat("89")));
        assertThat(next.runId()).isNotEqualTo(r.runId());
        assertThat(service.draft(SALES, next.runId(), advice)).isEmpty();
        assertThat(service.read(ADMIN, next.runId())).isEqualTo(next);
        var bad = run(line(flat("100"), flat("1")));
        assertThat(service.draft(ADMIN, bad.runId(),
                new Fixture(bad.runId(), bad.digest(), "v2", primary(bad).caseId(), Outcome.SELECTED))).isEmpty();
    }

    @Test
    void t01_t02_t03_finalBaseAndResetToListPreserveContract_andCompoundWithCeiling() {
        var fixed = discount(agreement("FINAL"), "volume", "8");
        var base = discount(agreement("BASE"), "volume", "8");
        var reset = new Adjustment("reset", 100, null, "RESET_LIST", d("0"));
        var line = line(fixed, base.toBuilder().rules(List.of(reset, base.rules().getFirst())).build())
                .toBuilder().quantity(d("120")).build();
        var row = primary(run(line));
        assertThat(row.baseline().net()).isEqualByComparingTo("9600");
        assertThat(row.candidate().net()).isEqualByComparingTo("8832");
        assertThat(row.candidate().rejected()).contains("reset:AGREEMENT_PROTECTED", "LIST:AGREEMENT");
        var compound = flat("100").toBuilder().rules(List.of(
                reduction("c", 1, "5"), reduction("b", 2, "10"), reduction("a", 3, "8"))).build();
        var result = primary(run(line.toBuilder().candidate(compound).build())).candidate();
        assertThat(result.net()).isEqualByComparingTo("9439.20");
        assertThat(result.unit()).isEqualByComparingTo("78.66");
        assertThat(result.erosionPct()).isEqualByComparingTo("21.34");
        assertThat(result.approvals()).contains("CEILING");
        assertThat(run(line(flat("100"), agreement("UNKNOWN"))).hold()).isTrue();
    }

    @Test
    void t15_t16_signedSlicesMinorUnitsAndFxExceptions() {
        var tiny = flat("1").toBuilder().schedule(new Schedule("usage", 1, RateTierModel.GRADUATED, List.of(
                new TierSpec(1, d("0"), d("1"), d(".005"), null),
                new TierSpec(2, d("1"), null, d(".005"), null)))).policy(null).build();
        var row = primary(run(line(tiny, tiny).toBuilder().quantity(d("2")).build()));
        assertThat(row.candidate().net()).isEqualByComparingTo(".02");
        assertThat(row.candidate().rounding()).isEqualTo("TIER_V1");
        assertThat(primary(run(line(flat(".005"), flat(".005")).toBuilder().quantity(d("2")).build()))
                .candidate().net()).isEqualByComparingTo(".01");
        assertThat(currencyPrice("JPY", "3023.4875")).isEqualByComparingTo("3023");
        assertThat(currencyPrice("KWD", "12.3456")).isEqualByComparingTo("12.346");
        var fx = new Fx("fx-v2", d("100"), d("1.2"), DATE, DATE.plusDays(3), true, true, true);
        var converted = flat("100").toBuilder().list(null).fx(fx).build();
        assertThat(primary(run(line(flat("100"), converted))).candidate().net()).isEqualByComparingTo("120");
        assertThat(primary(run(line(flat("100"), flat("99").toBuilder().fx(fx).build()))).candidate().net())
                .isEqualByComparingTo("99");
        assertThat(run(line(flat("100"), converted.toBuilder().fx(null).build())).hold()).isTrue();
        assertThat(run(line(tiny, tiny).toBuilder().currency("JPY").build()).hold()).isTrue();
    }

    @Test
    void t23_replayUsesRecordedInputsAndDigest_notChangedRulesOrSegment_andSalesCannotReadMargins() {
        var input = line(flat("100"), flat("90"));
        var r = run(input);
        var identical = run(input);
        assertThat(identical.digest()).isEqualTo(r.digest());
        assertThat(identical.runId()).isNotEqualTo(r.runId());
        run(input.toBuilder().segment("other").candidate(discount(flat("80"), "new", "15")).build());
        clearInvocations(bulk);
        assertThat(service.replay(ADMIN, r.runId()).digest()).isEqualTo(r.digest());
        assertThat(primary(service.read(SALES, r.runId())).candidate().margin()).isNull();
        assertThat(json.writeValueAsString(service.replay(SALES, r.runId()))).doesNotContain("minimumNet", "unitCost", "ERP");
        assertThatThrownBy(() -> service.replay(ADMIN, UUID.randomUUID())).isInstanceOf(BusinessException.class);
        verifyNoInteractions(bulk);
    }

    @Test
    void disabledByDefaultTenantIsolationAndNoPlaceholderCostPass() {
        var plan = new ReleasePlan("book", "v1", "v2", false, List.of(line(flat("2"), flat("1"))));
        var disabled = new ReleaseCheckService(new ReleaseCheckProperties(false, null, false), bulk, json, store);
        assertThatThrownBy(() -> disabled.run(ADMIN, plan)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.run(token("other", "author", "Admin"), plan)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.run(SALES, plan)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(bulk);
        var placeholder = flat("80").toBuilder().policy(new Policy("p", d("10"), "placeholder",
                d("25"), null, null, null)).build();
        var r = run(line(flat("80"), placeholder));
        assertThat(r.hold()).isTrue();
        assertThatThrownBy(() -> service.read(token("other", "seller", "CPQ.User"), r.runId()))
                .isInstanceOf(BusinessException.class);
    }

    private BigDecimal currencyPrice(String currency, String value) {
        return run(line(flat(value), flat(value)).toBuilder().currency(currency).build()).currencies()
                .get(currency).getFirst().candidate().net();
    }

    private ReleaseReport run(Line... lines) {
        return service.run(ADMIN, new ReleasePlan("book", "v1", "v2", false, List.of(lines)));
    }

    private static Row primary(ReleaseReport r) {
        return r.currencies().get("USD").stream().filter(row -> row.kind().equals("REQUEST")).findFirst().orElseThrow();
    }

    private static Line line(Terms a, Terms b) {
        return new Line("L", "p1", "sku", "seat", "account", "enterprise", "direct", "US", "USD",
                DATE, d("1"), d("1"), null, a, b);
    }

    private static Terms tier(RateTierModel model) {
        return flat("1").toBuilder().policy(new Policy("tier-policy", d(".01"), "ERP",
                d("25"), null, null, null)).schedule(new Schedule("meter", 1, model, List.of(
                new TierSpec(1, d("0"), d("1000"), d(".10"), null),
                new TierSpec(2, d("1000"), null, d(".08"), null)))).build();
    }

    private static Terms flat(String price) {
        return Terms.builder().procedure("proc-1").rulesVersion("rules-1").list(d(price)).rules(List.of())
                .policy(new Policy("finance", d("1"), "ERP", d("25"), null, d("20"), "HIGH")).build();
    }

    private static Terms agreement(String kind) {
        return flat("100").toBuilder().agreement(new Agreement("a1", kind, d("80"), List.of("volume", "seller"))).build();
    }

    private static Terms discount(Terms t, String id, String pct) {
        return t.toBuilder().rules(List.of(reduction(id, 1, pct))).build();
    }

    private static Adjustment reduction(String id, int priority, String pct) {
        return new Adjustment(id, priority, null, "DISCOUNT", d(pct));
    }

    private static BigDecimal d(String number) {
        return new BigDecimal(number);
    }

    private static JwtAuthenticationToken token(String tenant, String subject, String role) {
        var jwt = Jwt.withTokenValue("fixture").header("alg", "none").claim("tid", tenant).subject(subject).build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor(role))));
    }

    /** Only serialized data crosses service instances. Database transitions have a separate PostgreSQL test. */
    private static final class FixtureStore implements ReleaseRunStore {
        private final Map<UUID, Entry> rows = new HashMap<>();
        private final Map<String, UUID> latest = new HashMap<>();

        public void begin(String tenant, UUID id, String book, String author, String plan) {
            UUID prior = latest.put(book, id);
            rows.computeIfPresent(prior, (_, e) -> new Entry(e.author(), e.planJson(), e.evidenceJson(),
                    e.digest(), false, true, e.reviewer(), e.reason()));
            rows.put(id, new Entry(author, plan, null, null, true, true, null, null));
        }

        public boolean complete(String tenant, UUID id, String evidence, String digest, boolean hold) {
            Entry e = rows.get(id);
            rows.put(id, new Entry(e.author(), e.planJson(), evidence, digest, true, hold, null, null));
            return true;
        }

        public boolean review(String tenant, UUID id, String digest, String reviewer, String reason) {
            Entry e = rows.get(id);
            rows.put(id, new Entry(e.author(), e.planJson(), e.evidenceJson(), digest, true, false, reviewer, reason));
            return true;
        }

        public Optional<Entry> find(String tenant, UUID id) {
            return Optional.ofNullable(rows.get(id));
        }
    }
}
