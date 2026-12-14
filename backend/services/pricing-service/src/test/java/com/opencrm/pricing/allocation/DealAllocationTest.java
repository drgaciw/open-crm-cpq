package com.opencrm.pricing.allocation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.allocation.DealAllocation.*;
import com.opencrm.pricing.allocation.DealAllocationProperties.*;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.*;
import com.opencrm.pricing.execution.margin.MarginProperties;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.integration.pricebook.*;
import com.opencrm.pricing.pooling.*;
import com.opencrm.pricing.procedure.*;
import com.opencrm.pricing.product.*;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.junit.jupiter.api.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

import static com.opencrm.pricing.allocation.DealAllocationProperties.Eligibility.*;
import static com.opencrm.pricing.procedure.ProcedureStageType.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Tag("unit")
class DealAllocationTest {
    private static final LocalDate JAN = LocalDate.of(2026, 1, 1);
    private static final LocalDate FEB = JAN.plusMonths(1);
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private final DealAllocationProperties config = new DealAllocationProperties();
    private final PoolingProperties pooling = new PoolingProperties();
    private final CostBasisLookup costs = mock(CostBasisLookup.class);
    private final ContractedPriceLookup contracts = mock(ContractedPriceLookup.class);
    private final RuleSetRepository ruleSets = mock(RuleSetRepository.class);
    private final RuleRepository rules = mock(RuleRepository.class);
    private final PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
    private final DealAllocationLedger ledger = mock(DealAllocationLedger.class);
    private final Map<String, ProductEntryResolveDto> entries = new HashMap<>();
    private final List<PricingProduct> products = new ArrayList<>();
    private final MarginProperties margin = new MarginProperties();
    private final PoolSchedule.PoolScheduleBuilder schedule = PoolSchedule.builder()
            .tenantId("T").account("AC").channel("DIRECT").currency("USD").region("NA")
            .version("pool-v1").procedureKey("standard").procedureVersion(3).unit("SEAT")
            .qualifiers(Set.of(ProductCategory.SUBSCRIPTION)).recipients(Set.of(ProductCategory.SUBSCRIPTION))
            .tiers(List.of(new LineInputs.VolumeTier("T100", 100, d(".10"))));
    private DealAllocationService service;

    @BeforeEach
    void setup() {
        login("T", "ROLE_DEAL_DESK");
        var customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("AC")).thenReturn(Optional.of(Customer.builder()
                .externalId("AC").name("AC").region(com.opencrm.pricing.customer.CustomerRegion.NA).build()));
        var catalog = mock(PricingProductRepository.class);
        when(catalog.findByExternalIdInAndDeletedFalse(any())).thenReturn(products);
        var books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(7L).priceBookCurrency("USD").entries(entries).build());
        var procedures = mock(PricingProcedureService.class);
        when(procedures.get("standard", 3)).thenReturn(new PricingProcedureDto(1L, "uuid", "standard", 3,
                "standard", List.of(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE),
                ProcedureStatus.RELEASED, JAN.atStartOfDay().toInstant(java.time.ZoneOffset.UTC)));
        var engine = new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler()));
        var execution = new PricingExecutionService(customers, catalog, ruleSets, rules, books, audits,
                new PricingContextValidator(), new MetricsCalculator(), JSON, engine);
        execution.setQuantityPooling(new QuantityPooling(pooling, procedures, contracts, costs, new WaterfallExecutor()));
        pooling.setEnabled(true);
        config.setEnabled(true);
        service = new DealAllocationService(config, pooling, execution, costs, new CurrencyRounding(RoundingMode.HALF_UP),
                margin, engine, ledger, JSON);
        for (String sku : List.of("A", "B", "C", "D")) {
            products.add(PricingProduct.builder().externalId(sku).category(ProductCategory.SUBSCRIPTION)
                    .unitOfMeasure("SEAT").build());
            entries.put(sku, ProductEntryResolveDto.builder().entryMatched(true).currency("USD")
                    .listPrice(d("100")).build());
        }
        when(costs.find(any(), any(), any())).thenAnswer(call -> Optional.of(new UnitCost(
                call.getArgument(0), "SEAT", d("55"), "USD", JAN, 1, Map.of())));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void n3Ac1_t26_tenAcrossABC_is334_333_333_inAnyOrder() throws Exception {
        quote(item("C"), item("A"), item("B"));
        var plan = service.preview(fixed("10"));
        assertThat(plan.shares()).extracting(Share::lineId).containsExactly("A", "B", "C");
        assertThat(plan.shares()).extracting(Share::discount).containsExactly(d("3.34"), d("3.33"), d("3.33"));
        quote(item("B"), item("C"), item("A"));
        assertThat(service.preview(fixed("10"))).isEqualTo(plan);
        assertThat(JSON.writeValueAsString(plan)).doesNotContain("unitCost", "55.00", "components", "tenantId");
        verifyNoInteractions(ledger, audits);
    }

    @Test
    void t26_targetIncludesProtectedLines_weightsExtendedNet_thenBreaksTiesByPeriod() {
        quote(item("A", FEB, 1, ELIGIBLE), item("B", JAN, 2, ELIGIBLE),
                item("A"), item("C", JAN, 1, PASS_THROUGH));
        var plan = service.preview(new Request("Q", "v1", null, d("489.98")));
        assertThat(plan.requested()).isEqualByComparingTo("10.02");
        assertThat(plan.shares()).extracting(Share::discount).containsExactly(d("2.51"), d("2.50"), d("5.01"), d("0.00"));
        assertThat(plan.shares().getFirst().period()).isEqualTo(JAN);
    }

    @Test
    void n3Ac2_t27_eightAllowedOfTen_blocksTwoShortWithoutOverrideOrProtectedSpill() {
        entries.get("A").setFloorPrice(d("92"));
        quote(item("A"), item("B", JAN, 1, LOCKED), item("C", JAN, 1, PASS_THROUGH),
                item("D", JAN, 1, INELIGIBLE));
        var plan = service.preview(fixed("10"));
        assertThat(plan.available()).isEqualByComparingTo("8.00");
        assertThat(plan.shortfall()).isEqualByComparingTo("2.00");
        assertThat(plan.routes()).contains("DEAL_DESK");
        assertThat(plan.shares()).allMatch(s -> s.discount().signum() == 0);
        assertThatThrownBy(() -> service.accept(new Acceptance(fixed("10"), plan.digest())))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }

    @Test
    void t27_saturatedLineRedistributesOnlyToRemainingEligibleNet() {
        entries.get("A").setFloorPrice(d("99"));
        quote(item("A"), item("B"), item("C", JAN, 2, ELIGIBLE));
        assertThat(service.preview(fixed("10")).shares()).extracting(Share::discount)
                .containsExactly(d("1.00"), d("3.00"), d("6.00"));
    }

    @Test
    void n3Ac3_t27_acceptReconcilesAndReversalConsumesRecordedCentsOnceWithoutRepricing() {
        quote(item("A"), item("B"), item("C"));
        var plan = service.preview(fixed("10"));
        var accepted = service.accept(new Acceptance(fixed("10"), plan.digest()));
        assertThat(accepted.shares().stream().map(Share::discount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualTo(d("10.00"));
        verify(ledger).insert("T", "desk", plan);
        when(ledger.consume("T", "desk", plan.digest())).thenReturn(Optional.of(plan), Optional.empty());
        entries.clear();
        assertThat(service.reverse(plan.digest()).shares()).extracting(Credit::discount)
                .containsExactly(d("-3.34"), d("-3.33"), d("-3.33"));
        assertThatThrownBy(() -> service.reverse(plan.digest())).isInstanceOf(BusinessException.class);
    }

    @Test
    void n3Ac3_t27_changedEligibilityPriceOrRequestRequiresReevaluation() {
        quote(item("A"), item("B"));
        var request = new Acceptance(fixed("10"), service.preview(fixed("10")).digest());
        quote(item("A"), item("B", JAN, 1, LOCKED));
        assertThatThrownBy(() -> service.accept(request)).isInstanceOf(BusinessException.class);
        quote(item("A"), item("B"));
        entries.get("B").setListPrice(d("101"));
        assertThatThrownBy(() -> service.accept(request)).isInstanceOf(BusinessException.class);
        entries.get("B").setListPrice(d("100"));
        assertThatThrownBy(() -> service.accept(new Acceptance(fixed("11"), request.digest())))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }

    @Test
    void a8_t18_list100_base80_net72_separates28ErosionAnd10Discretionary_finalProtected() {
        for (String sku : List.of("A", "B", "C")) {
            when(contracts.find("AC", sku, "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                    sku, "AC", sku, "USD", d("80"), JAN, null, "contract", null,
                    ContractedPriceApplicationMode.BASE, List.of("DEAL_DISCOUNT"))));
        }
        schedule.terms(Map.of("A", new PoolSchedule.Terms("contract", PoolSchedule.Mode.BASE, Set.of("DEAL_DISCOUNT")),
                "B", new PoolSchedule.Terms("contract", PoolSchedule.Mode.FINAL, Set.of("DEAL_DISCOUNT")),
                "C", new PoolSchedule.Terms("contract", PoolSchedule.Mode.BASE, Set.of("T100"))));
        quote(item("A"), item("B"), item("C"));
        var plan = service.preview(fixed("8"));
        assertThat(plan.shares()).extracting(Share::discount).containsExactly(d("8.00"), d("0.00"), d("0.00"));
        var a = plan.shares().getFirst();
        assertThat(a.net()).isEqualByComparingTo("72");
        assertThat(a.erosion()).isEqualByComparingTo(".28");
        assertThat(a.discretionary()).isEqualByComparingTo(".10");
    }

    @Test
    void a1_t26_scheduleCannotWidenFinalRestrictedOrAmbiguousAgreement() {
        var terms = new PoolSchedule.Terms("contract", PoolSchedule.Mode.BASE, Set.of("DEAL_DISCOUNT"));
        schedule.terms(Map.of("A", terms, "B", terms, "C", terms));
        when(contracts.find("AC", "A", "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "A", "AC", "A", "USD", d("80"), JAN, null, "contract", null,
                ContractedPriceApplicationMode.FINAL, List.of())));
        when(contracts.find("AC", "B", "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "B", "AC", "B", "USD", d("80"), JAN, null, "contract", null,
                ContractedPriceApplicationMode.BASE, List.of("TIER_VOLUME"))));
        when(contracts.find("AC", "C", "USD", JAN)).thenReturn(Optional.of(new ContractedPriceDto(
                "C", "AC", "C", "USD", d("80"), JAN, null, "contract", null)));
        quote(item("A"), item("B"), item("C"), item("D"));
        var plan = service.preview(fixed("10"));
        assertThat(plan.shares()).extracting(Share::discount)
                .containsExactly(d("0.00"), d("0.00"), d("0.00"), d("10.00"));
        assertThat(plan.shares().get(2).reasons()).contains("AGREEMENT_REVIEW");
        assertThat(plan.status()).isEqualTo(Status.REQUIRES_APPROVAL);
        assertThat(plan.routes()).contains("DEAL_DESK");
    }

    @Test
    void a8_t19_55Cost25Percent_requires7334_not7333_missingCostFailsClosed() {
        schedule.minimumMargin(d(".25"));
        quote(item("A"));
        assertThat(service.preview(fixed("26.67")).shortfall()).isEqualTo(d("0.01"));
        assertThat(service.preview(fixed("26.66")).shares().getFirst().net()).isEqualByComparingTo("73.34");
        when(costs.find("A", JAN, JAN)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.preview(fixed("1"))).isInstanceOf(BusinessException.class);
    }

    @Test
    void a8_t19_guidanceAndCeilingIndependentPerPeriod_noSelfApproval() {
        schedule.guidanceMargin(d(".25")).ceiling(d(".20"));
        quote(item("A"), item("A", FEB, 1, LOCKED));
        var plan = service.preview(fixed("26.67"));
        assertThat(plan.shares()).hasSize(2);
        assertThat(plan.shares().getFirst().reasons()).contains("MARGIN_GUIDANCE_BREACH", "DISCOUNT_CEILING");
        assertThat(plan.shares().getLast().reasons()).doesNotContain("MARGIN_GUIDANCE_BREACH", "DISCOUNT_CEILING");
        assertThat(plan.routes()).contains("DEAL_DESK");
        assertThatThrownBy(() -> service.accept(new Acceptance(fixed("26.67"), plan.digest())))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }

    @Test
    void a8_t19_zeroNetCannotSkipMarginReview() {
        margin.setSource(MarginSource.COST_BASIS);
        quote(item("A"));
        var plan = service.preview(fixed("100"));
        assertThat(plan.status()).isEqualTo(Status.REQUIRES_APPROVAL);
        assertThat(plan.shares().getFirst().reasons()).contains("MARGIN_NOT_APPLICABLE");
        assertThat(plan.routes()).contains("DEAL_DESK");
    }

    @Test
    void t26_rejectsOverlargeCurrencyAmountsBeforeExpandingExponent() {
        quote(item("A"));
        assertThatThrownBy(() -> service.preview(fixed("1E+1000"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.preview(new Request("Q", "v1", null, d("1E-1000"))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void t26_rejectsAmbiguousOrSubCentRequestsAndNonDiscountTargets() {
        quote(item("A"));
        for (var invalid : List.of(fixed("1.001"), fixed("0"), fixed("-1"),
                new Request("Q", "v1", d("10"), d("90")), new Request("Q", "v1", null, null),
                new Request("Q", "v1", null, d("101")))) {
            assertThatThrownBy(() -> service.preview(invalid)).isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void t26_allocationSurvivesSecondPoolApplyAfterRuleResetsPricesToList() {
        schedule.scope(PoolSchedule.Scope.QUOTE);
        quote(item("A", JAN, 60, ELIGIBLE), item("B", JAN, 50, ELIGIBLE));
        when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("rules").build()));
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(Rule.builder().id(1L).name("reset").priority(1).content("""
                        package allocation;
                        import com.opencrm.pricing.waterfall.PricingLineResult;
                        rule "reset to list" when
                          $line : PricingLineResult()
                        then
                          $line.setUnitPrice($line.getListPrice());
                          $line.setFinalPrice($line.getListPrice().multiply(java.math.BigDecimal.valueOf($line.getQuantity())));
                        end
                        """).build()));

        // Only the combined 110 seats earn T100. The second pool pass restores $5,400 + $4,500.
        var request = fixed("11");
        var preview = service.preview(request);
        assertThat(preview.shares()).allSatisfy(share -> {
            assertThat(share.before().tierId()).isEqualTo("T100");
            assertThat(share.before().normalizedQuantity()).isEqualByComparingTo("110");
        });
        assertThat(preview.shares()).extracting(Share::discount).containsExactly(d("6.00"), d("5.00"));
        assertThat(preview.shares()).extracting(Share::net).containsExactly(d("5394.00"), d("4495.00"));
        var accepted = service.accept(new Acceptance(request, preview.digest()));
        assertThat(accepted.shares()).isEqualTo(preview.shares());
        verify(ledger).insert("T", "desk", preview);
    }

    @Test
    void t26_poolTierPrecedesAllocationAndZeroListRatesAreNotApplicable() {
        entries.get("B").setListPrice(BigDecimal.ZERO);
        quote(item("A", JAN, 100, ELIGIBLE), item("B"));
        var plan = service.preview(fixed("10"));
        assertThat(plan.shares().getFirst().net()).isEqualByComparingTo("8990.00");
        assertThat(plan.shares().getLast().erosion()).isNull();
        assertThat(plan.shares().getLast().discretionary()).isNull();
    }

    @Test
    void t27_equivalentDecimalScalePinsSameRequestAndAcceptedEvidenceRoundTrips() throws Exception {
        quote(item("A"), item("B"));
        var plan = service.preview(fixed("10"));
        assertThat(service.preview(fixed("10.00")).digest()).isEqualTo(plan.digest());
        assertThat(JSON.readValue(JSON.writeValueAsString(plan.accepted()), DealAllocation.class))
                .isEqualTo(plan.accepted());
    }

    @Test
    void a8_t19_rechecksEnabledMarginRuleAfterDiscount_andIdentifiesFailingPeriod() {
        margin.setSource(MarginSource.COST_BASIS);
        quote(item("A"), item("A", FEB, 1, LOCKED));
        var plan = service.preview(fixed("20"));
        assertThat(plan.status()).isEqualTo(Status.REQUIRES_APPROVAL);
        assertThat(plan.routes()).containsExactly("DEAL_DESK");
        assertThat(plan.shares().getFirst().reasons()).contains("MARGIN_BELOW_FLOOR");
        assertThat(plan.shares().getLast().reasons()).doesNotContain("MARGIN_BELOW_FLOOR");
    }

    @Test
    void t27_costVersionDriftAndPlaceholderCostCannotPass() {
        quote(item("A"));
        var plan = service.preview(fixed("10"));
        when(costs.find("A", JAN, JAN)).thenReturn(Optional.of(new UnitCost("A", "SEAT", d("55"), "USD", JAN, 2, Map.of())));
        assertThatThrownBy(() -> service.accept(new Acceptance(fixed("10"), plan.digest())))
                .isInstanceOf(BusinessException.class);
        when(costs.find("A", JAN, JAN)).thenReturn(Optional.of(new UnitCost("A", "SEAT", d("0"), "USD", JAN, 3, Map.of())));
        assertThatThrownBy(() -> service.preview(fixed("10"))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }

    @Test
    void t26_serverManifestBindsExplicitPeriodProtection() {
        String q = "opencrm.pricing.allocation.quotes[0].";
        String i = q + "items[0].";
        new ApplicationContextRunner().withUserConfiguration(BindAllocation.class)
                .withPropertyValues("opencrm.pricing.allocation.enabled=true", q + "tenant-id=T", q + "account=AC",
                        q + "quote-id=Q", q + "version=v1", q + "currency=USD", q + "region=NA",
                        q + "pricing-date=2026-01-01", q + "term-start-date=2026-01-01", q + "duration-in-months=12",
                        i + "line-id=A", i + "sku=A", i + "quantity=1", i + "eligibility=LOCKED",
                        i + "pool.line-id=A-2026-01-01", i + "pool.version=pool-v1", i + "pool.channel=DIRECT",
                        i + "pool.billing-unit=SEAT", i + "pool.start=2026-01-01", i + "pool.end-exclusive=2026-02-01")
                .run(app -> {
                    var bound = app.getBean(DealAllocationProperties.class);
                    assertThat(bound.isEnabled()).isTrue();
                    assertThat(bound.getQuotes().getFirst().items()).containsExactly(item("A", JAN, 1, LOCKED));
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DealAllocationProperties.class)
    static class BindAllocation {}

    @Test
    void t27_defaultOffWrongTenantAndSellerCannotProposeOrReverse() {
        quote(item("A"));
        assertThat(new DealAllocationProperties().isEnabled()).isFalse();
        config.setEnabled(false);
        assertThatThrownBy(() -> service.preview(fixed("10"))).isInstanceOf(BusinessException.class);
        config.setEnabled(true);
        login("other", "ROLE_DEAL_DESK");
        assertThatThrownBy(() -> service.preview(fixed("10"))).isInstanceOf(BusinessException.class);
        login("T", "ROLE_CPQ_USER");
        assertThatThrownBy(() -> service.preview(fixed("10"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.reverse("a".repeat(64))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(ledger);
    }

    private void quote(Item... items) {
        pooling.setSchedules(List.of(schedule.build()));
        config.setQuotes(List.of(new Quote("T", "Q", "v1", "AC", "USD", "NA", JAN, JAN, 12, List.of(items))));
    }

    private static void login(String tenant, String role) {
        Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "none").subject("desk").claim("tid", tenant).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority(role))));
    }

    private static Item item(String id) {
        return item(id, JAN, 1, ELIGIBLE);
    }

    private static Item item(String id, LocalDate start, int quantity, Eligibility eligibility) {
        return new Item(id, id, quantity, eligibility,
                new PoolLine(id + "-" + start, "pool-v1", "DIRECT", null, null, "SEAT", start, start.plusMonths(1)));
    }

    private static Request fixed(String amount) {
        return new Request("Q", "v1", d(amount), null);
    }

    private static BigDecimal d(String number) {
        return new BigDecimal(number);
    }
}
