package com.opencrm.pricing.acceptance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.conversion.ConversionPricingDtos.*;
import com.opencrm.pricing.conversion.ConversionPricingService;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.CostComponent;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.currency.*;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.customer.CustomerSegment;
import com.opencrm.pricing.execution.CalculationReplayService;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayMode;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayOutcome;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.guidance.GuidanceBandService;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.*;
import com.opencrm.pricing.maintenance.MaintenancePricingService;
import com.opencrm.pricing.optimization.AdvisoryComparisonRequest;
import com.opencrm.pricing.optimization.EligibleOfferCatalog;
import com.opencrm.pricing.optimization.EligibleOfferCatalog.CatalogOffer;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.*;
import com.opencrm.pricing.optimization.PriceOptimizationRequest;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.*;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.ramp.migration.HybridMigrationPolicy;
import com.opencrm.pricing.ramp.migration.InMemoryMigrationCreditConsumptionLedger;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
import com.opencrm.pricing.ratetier.RateTierEvaluator;
import com.opencrm.pricing.ratetier.RateTierEvaluator.TierSpec;
import com.opencrm.pricing.ratetier.RateTierModel;
import com.opencrm.pricing.releasecheck.ReleasePlan;
import com.opencrm.pricing.renewal.*;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.opencrm.pricing.ratetier.RateTierModel.*;
import static com.opencrm.pricing.renewal.RenewalUpliftRungKind.*;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * December 11 pricing matrix. DRG-1029 remains specification-only in
 * docs/backlog/REQ-pricing-dealer-price-lists.md (D1, D3, D4, D5 and AC-DL-4 need owner decisions).
 */
@Tag("unit")
class PricingLoop6Dec11AcceptanceTest {
    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 11);
    private static final LocalDate LOCK_END = LocalDate.of(2027, 3, 31);
    private static final BigDecimal LIST = bd("100");

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static RenewalUpliftRung clause(RenewalUpliftMode mode, BigDecimal override) {
        return new RenewalUpliftRung(CLAUSE, "clause", mode, null, null, null, null, null,
                null, null, null, null, override, LOCK_END, null, null);
    }

    private static RenewalUpliftResult renew(LocalDate date, BigDecimal exit, boolean applied,
                                            RenewalUpliftRung... rungs) {
        var pins = new RenewalPriceAsOfPins(null, null, null, date, "book-v1", null, null, null, null);
        return new RenewalUpliftResolver().resolve(new RenewalUpliftRequest("USD", exit, ONE, 12, pins,
                List.of(rungs), null, null, null, null, date, applied, null));
    }

    // CAM PricingRenewalResolveClientTest#callsPricingResolveWithAllFiveRungsAndMapsWinningFieldSources
    // Quote AssetRenewalDraftsTest#pricingResolveEndpointPricesCanonicalFiveRungCapTo105Scale4AndAuditsThreeWinningFieldSources
    @Test
    @DisplayName("DRG-567 A2 T04–T06 | Lock through March 31, then one capped uplift with three sources")
    void renewalCombinesFieldSourcesAfterLockExpires() {
        var mode = clause(RenewalUpliftMode.UPLIFT_PCT, null);
        var rate = new RenewalUpliftRung(LINE, "line", null, null, bd("7"), null,
                null, null, null, null, null, null);
        var account = new RenewalUpliftRung(ACCOUNT, "account", RenewalUpliftMode.SAME, null, null, null,
                null, null, null, null, null, null);
        var cap = new RenewalUpliftRung(AGREEMENT, "cap", null, null, null, bd("5"),
                null, null, null, null, null, null);
        var terms = new RenewalUpliftRung[]{mode, rate, cap, account};
        var locked = renew(LOCK_END, LIST, false, terms);
        assertThat(locked.priceLocked()).isTrue();
        assertThat(locked.unitPrice()).isEqualByComparingTo(LIST);

        var first = renew(LOCK_END.plusDays(1), locked.unitPrice(), false, terms);
        assertThat(first.priceLocked()).isFalse();
        assertThat(first.unitPrice()).isEqualTo(bd("105.0000"));
        assertThat(first.mode().rung()).isEqualTo(CLAUSE);
        assertThat(first.mode().value()).isEqualTo(RenewalUpliftMode.UPLIFT_PCT);
        assertThat(first.percentPoints().rung()).isEqualTo(LINE);
        assertThat(first.percentPoints().value()).isEqualByComparingTo("7");
        assertThat(first.maxIncreasePct().rung()).isEqualTo(AGREEMENT);
        assertThat(first.maxIncreasePct().value()).isEqualByComparingTo("5");
        var repeated = renew(LOCK_END.plusDays(2), first.unitPrice(), true, terms);
        assertThat(repeated.unitPrice()).isEqualTo(first.unitPrice());

        var override = clause(RenewalUpliftMode.UPLIFT_PCT, bd("106"));
        assertThat(renew(LOCK_END.plusDays(1), LIST, false, override, rate, cap).resolution())
                .isEqualTo(RenewalUpliftResolution.PRICE_PROTECTION_CONFLICT);
    }

    @Test
    @DisplayName("DRG-567 A2 T05–T06 | Missing instructions, SAME and START_FROM_SCRATCH are distinct")
    void renewalRequiresExplicitInstructions() {
        var date = LOCK_END.plusDays(1);
        assertThat(renew(date, LIST, false).resolution()).isEqualTo(RenewalUpliftResolution.UNRESOLVED_RENEWAL_MODE);
        assertThat(renew(date, LIST, false, clause(RenewalUpliftMode.UPLIFT_PCT, null)).resolution())
                .isEqualTo(RenewalUpliftResolution.UNRESOLVED_UPLIFT);
        assertThat(renew(date, LIST, false, clause(RenewalUpliftMode.SAME, null)).unitPrice())
                .isEqualByComparingTo(LIST);
        var reset = renew(date, LIST, false, clause(RenewalUpliftMode.START_FROM_SCRATCH, null));
        assertThat(reset.resolution()).isEqualTo(RenewalUpliftResolution.START_FROM_SCRATCH);
        assertThat(reset.unitPrice()).isNull();
    }

    private static BigDecimal rate(RateTierModel model, String currency, String version,
                                   int units, List<TierSpec> tiers) {
        var schedule = new RateTierEvaluator.ScheduleSnapshot("usage", 1, "tenant", "SKU", "API_CALL",
                currency, model, "CALL", AS_OF, null, tiers, version);
        return RateTierEvaluator.evaluate(schedule, BigDecimal.valueOf(units), AS_OF).totalAmount();
    }

    // CAM parity: UsagePeriodRateCalculatorTest#drg1024WorkedExamplesBoundaryAnd100ReplayDeterminism.
    @Test
    @DisplayName("DRG-1024 A6 T15 | The same 6,500 units use marginal, all-units or flat pricing")
    void usagePricingRespectsTheScheduleModel() {
        var rates = List.of(new TierSpec(1, ZERO, bd("1000"), bd("0.10"), ZERO),
                new TierSpec(2, bd("1000"), bd("5000"), bd("0.08"), ZERO),
                new TierSpec(3, bd("5000"), null, bd("0.05"), ZERO));
        var fees = List.of(new TierSpec(1, ZERO, bd("1000"), ZERO, bd("50")),
                new TierSpec(2, bd("1000"), bd("5000"), ZERO, bd("150")),
                new TierSpec(3, bd("5000"), null, ZERO, bd("250")));
        assertThat(rate(GRADUATED, "USD", "v1", 6500, rates)).isEqualByComparingTo("495");
        assertThat(rate(VOLUME, "USD", "v1", 6500, rates)).isEqualByComparingTo("325");
        assertThat(rate(STAIRSTEP, "USD", "v1", 6500, fees)).isEqualByComparingTo("250");
    }

    // CAM UsagePeriodRateCalculatorTest#versionedRoundingParityV1AndV2AndFailClosedUnsupportedCombos
    @Test
    @DisplayName("DRG-1024 / DRG-1028 T15–T16 | v1 rounds each tier to cents, v2 uses currency minor units")
    void roundingVersionControlsTheRoundingPointAndScale() {
        var halfCent = bd("0.005");
        var split = List.of(new TierSpec(1, ZERO, ONE, halfCent, ZERO),
                new TierSpec(2, ONE, null, halfCent, ZERO));
        var combined = List.of(new TierSpec(1, ZERO, null, halfCent, ZERO));
        assertThat(rate(GRADUATED, "USD", "v1", 2, split)).isEqualTo(bd("0.02"));
        assertThat(rate(GRADUATED, "USD", "v1", 2, combined)).isEqualTo(bd("0.01"));
        assertThat(rate(GRADUATED, "JPY", "v2", 1, List.of(new TierSpec(1, ZERO, null, bd("3023.4875"), ZERO))))
                .isEqualTo(bd("3023"));
        assertThat(rate(GRADUATED, "KWD", "v2", 1, List.of(new TierSpec(1, ZERO, null, bd("12.3456"), ZERO))))
                .isEqualTo(bd("12.346"));
        assertThatThrownBy(() -> RateTierEvaluator.resolveNewScheduleAmountScale("KWD", "v1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("INVALID_RATE_TIER_SCHEDULE"));
    }

    // Regional > global for published same-currency entries is owned by pricebook-service:
    // PriceBookInternalResolutionServiceTest#publishedRegionalEntryWinsAndOnlyMissingSkusUseThePublishedSameCurrencyDefault.
    @Test
    @DisplayName("DRG-1028 A6 T16 | Missing FX fails with 422, authorized aged FX pins the exact rate")
    void currencyConversionRequiresEvidenceAndExplicitAuthorization() {
        var rates = mock(CurrencyRateRepository.class);
        var lookup = new CurrencyRateService(rates);
        var rounding = new CurrencyRounding(RoundingMode.HALF_UP);
        var request = new CurrencyConversionService.Request("USD", "JPY", AS_OF, bd("19.99"));
        var denied = new CurrencyConversionService(lookup, rounding, Optional.empty());
        assertThatThrownBy(() -> denied.convert(request)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("FX_NOT_AUTHORIZED"));

        var authorized = new CurrencyConversionService(lookup, rounding,
                Optional.of((req, pin) -> CurrencyConversionPolicy.Decision.ALLOW_AGED));
        assertThatThrownBy(() -> authorized.convert(request)).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.getStatus().value()).isEqualTo(422);
            assertThat(ex.getMessage()).isEqualTo("ABSENT_COVERING_RATE");
        });

        var start = AS_OF.minusDays(30);
        when(rates.findEffectiveRate("USD", "JPY", AS_OF)).thenReturn(Optional.of(CurrencyRate.builder()
                .id(42L).version(7L).fromCurrency("USD").toCurrency("JPY").effectiveFrom(start)
                .effectiveTo(AS_OF).rate(bd("151.25")).build()));
        var result = authorized.convert(request);
        assertThat(result.classification()).isEqualTo("AGED_IN_WINDOW_RATE");
        assertThat(result.pin()).isEqualTo(new CurrencyConversionService.RatePin(
                42L, start, "USD->JPY", 7L, bd("151.25"), AS_OF, 30L));
        assertThat(result.amount()).isEqualByComparingTo("3023");
    }

    // PricingThroughputMeasurementTest#measureOfflinePricing records 1-line, 500-line and bulk observations.
    @Test
    @DisplayName("DRG-1022 T24 / DRG-1091 | Offline release plans preserve opt-in flag for HTTP 400 rejection while defaulting absent/false off")
    void promotionsStayDisabled() {
        assertThat(new ReleasePlan("book", "v1", "v2", false, List.of()).promotionsEnabled()).isFalse();
        assertThat(new ReleasePlan("book", "v1", "v2", true, List.of()).promotionsEnabled()).isTrue();
    }

    @Test
    @DisplayName("DRG-571 A9 T20 | 64 to 80 cores, 92/365 forward charge separate from lapsed coverage")
    void maintenanceSeparatesForwardChargesFromArrearsAndReinstatement() {
        var service = new MaintenancePricingService();
        var source = new PerpetualLicenceProvenance("perpetual", "v1", "CORES");
        var standard = new PolicyRungInput(PrecedenceRung.AGREEMENT, "agreement", bd("20"), ZERO, true, null);
        var current = service.evaluate(new MaintenancePricingRequest("USD", MaintenanceBasis.LICENCE_NET,
                bd("2500"), bd("64"), bd("80"), bd("80"), null, 0, List.of(standard), 92, 365, ZERO, source));
        assertThat(current.unitMaintenanceAnnual()).isEqualByComparingTo("500");
        assertThat(current.deltaQuantity()).isEqualByComparingTo("16");
        assertThat(current.forwardMaintenanceAmount()).isEqualByComparingTo("2016.44");
        assertThat(current.reinstatement().enabled()).isFalse();
        assertThat(current.totalDue()).isEqualByComparingTo(current.forwardMaintenanceAmount());

        var optedIn = new PolicyRungInput(PrecedenceRung.AGREEMENT, "agreement", bd("20"), ZERO, true,
                new ReinstatementPolicyInput(true, bd("10"), 180, 365));
        var lapsed = service.evaluate(new MaintenancePricingRequest("USD", MaintenanceBasis.LICENCE_NET,
                bd("2500"), bd("64"), bd("80"), bd("80"), bd("32000"), 90, List.of(optedIn),
                92, 365, bd("1250"), source));
        assertThat(lapsed.forwardMaintenanceAmount()).isEqualByComparingTo(current.forwardMaintenanceAmount());
        assertThat(lapsed.arrearsAmount()).isEqualByComparingTo("1250");
        assertThat(lapsed.reinstatement().backMaintenanceAmount()).isEqualByComparingTo("7890.41");
        assertThat(lapsed.reinstatementFeeAmount()).isEqualByComparingTo("789.04");
        assertThat(lapsed.totalDue()).isEqualByComparingTo("11945.89");
    }

    private static final String TENANT = "11111111-1111-4111-8111-111111111111";

    private static ConversionPricingRequest conversion() {
        var prepaid = new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "Maintenance",
                bd("5000"), null, null, null, "prepaid");
        var trade = new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "Trade-in",
                null, bd("10000"), bd("40"), bd("3500"), "trade");
        return new ConversionPricingRequest("USD", AS_OF, ConversionBasis.SPEND_PARITY,
                LIST, bd("1.6"), QuantityRoundingMode.HALF_UP, 1, bd("20000"), bd("2.5"),
                null, null, List.of(prepaid, trade), true,
                new CreditTransferInput("support", "saas", LocalDate.of(2027, 6, 30)));
    }

    @Test
    @DisplayName("DRG-573 / DRG-1026 A9 T21–T22 | One-time credits reduce year one, display rounding reconciles")
    void creditsAndRoundedDisplayNeverReduceRecurringValue() {
        var settlement = new ConversionPricingService().evaluate(conversion());
        assertThat(settlement.grossAnnualAmount()).isEqualByComparingTo("50000");
        assertThat(settlement.credits()).extracting(c -> c.creditRef()).containsExactly("prepaid", "trade");
        assertThat(settlement.credits().getFirst().effectiveAmount()).isEqualByComparingTo("5000");
        assertThat(settlement.credits().getLast().effectiveAmount()).isEqualByComparingTo("3500");
        assertThat(settlement.netConversionAmount()).isEqualByComparingTo("41500");
        assertThat(settlement.ongoingRecurringAnnualAmount()).isEqualByComparingTo("50000");
        assertThat(settlement.targetQuantity()).isEqualByComparingTo("160");
        assertThat(settlement.effectiveMonthlyUnitPrice()).isEqualByComparingTo("26.04");
        assertThat(settlement.displayedMonthlyAnnualizedTotal()).isEqualByComparingTo("49996.80");
        assertThat(settlement.displayToAuthoritativeReconciliationDelta()).isEqualByComparingTo("3.20");
    }

    @Test
    @DisplayName("DRG-573 / DRG-1026 T22 | Immediate consumption blocks both direct and phased retries")
    void creditIdentityIsSharedWithHybridMigration() {
        var ledger = new InMemoryMigrationCreditConsumptionLedger();
        var immediate = new ConversionPricingService(new CurrencyRounding(RoundingMode.HALF_UP), ledger);
        var request = conversion();
        immediate.consumeCredits(TENANT, "user:ops", request);
        assertThat(ledger.isConsumed(TENANT, "trade")).isTrue();
        assertThat(ledger.isConsumed(TENANT, "prepaid")).isTrue();
        assertThatThrownBy(() -> immediate.consumeCredits(TENANT, "user:ops", request))
                .isInstanceOfSatisfying(BusinessException.class, PricingLoop6Dec11AcceptanceTest::alreadyConsumed);

        var hybrid = new HybridMigrationPolicy(12, ledger);
        var schedule = List.of(RampStep.builder().sequence(1).startMonth(1).months(6)
                .quantity(10).unitPrice(LIST).build());
        var old = PricingLineRequest.builder().productExternalId("support").lineItemType("ONPREM_SUPPORT")
                .billingFrequency("ANNUAL").schedule(schedule).metadata(Map.of("hybridMigration", Map.of(
                        "pairId", "pair", "role", "DECLINING", "startMonth", 1, "months", 6,
                        "bookValue", bd("10000"), "creditRef", "trade"))).build();
        var next = PricingLineRequest.builder().productExternalId("saas").lineItemType("HYBRID_MIGRATION_RAMP")
                .billingFrequency("ANNUAL").schedule(schedule).metadata(Map.of("hybridMigration", Map.of(
                        "pairId", "pair", "role", "RISING", "startMonth", 1, "months", 6))).build();
        var context = PricingContext.builder().currency("USD").durationInMonths(6).lineItems(List.of(old, next)).build();
        var plan = hybrid.prepare(context, Map.of(
                "support", PricingProduct.builder().externalId("support").currency("USD")
                        .productType(ProductType.ONPREM_SUPPORT).build(),
                "saas", PricingProduct.builder().externalId("saas").currency("USD")
                        .productType(ProductType.HYBRID_MIGRATION_RAMP).build()));
        var period = PricedPeriod.builder().sequence(1).startMonth(1).months(6).quantity(10)
                .netMonthly(bd("1000")).periodAmount(bd("6000")).build();
        var lines = List.of(PricingLineResult.builder().productExternalId("support").pricedPeriods(List.of(period)).build(),
                PricingLineResult.builder().productExternalId("saas").build());
        var retry = new HybridMigrationPolicy.CreditConsumptionContext(TENANT, "user:ops", "support", "saas", true);
        assertThatThrownBy(() -> hybrid.apply(plan, lines, retry))
                .isInstanceOfSatisfying(BusinessException.class, PricingLoop6Dec11AcceptanceTest::alreadyConsumed);
        assertThat(period.getMigrationCredit()).isNull();
        assertThat(period.getPeriodAmount()).isEqualByComparingTo("6000");
    }

    private static void alreadyConsumed(BusinessException ex) {
        assertThat(ex.getStatus().value()).isEqualTo(409);
        assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
    }

    private static final HardLimits LIMITS = new HardLimits(bd("0.25"), null, null, null, null);
    private static final BigDecimal COST = bd("55");
    private static final Instant GUARANTEE = Instant.parse("2027-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(AS_OF.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC);

    @AfterEach
    void clearCaller() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("DRG-1023 A6.1/A6.2 T18 | Clearing the 25% minimum does not clear 30% guidance")
    void floorAndGuidanceAreIndependentObserveOnlyFacts() {
        TestCallers.signInUser("reviewer", "Admin");
        var evaluator = new CommercialDiscountAndFloorEvaluator();
        var guidance = new Guidance(bd("0.30"), bd("0.40"), bd("0.55"), "band-v1");
        var below = new PeriodEvaluationInput("p1", LIST, bd("80"), bd("73.33"), COST, guidance, null, null, 1);
        var above = new PeriodEvaluationInput("p2", LIST, bd("80"), bd("73.34"), COST, guidance, null, null, 1);
        var failed = evaluator.buildObserveOnlyFact(below, MarginSource.COST_BASIS, LIMITS);
        var passed = evaluator.buildObserveOnlyFact(above, MarginSource.COST_BASIS, LIMITS);
        assertThat(failed.marginFloorOutcome().status()).isEqualTo(MarginFloorStatus.BREACHED);
        assertThat(passed.marginFloorOutcome().status()).isEqualTo(MarginFloorStatus.CLEARED);
        assertThat(passed.bc04FactSignals()).containsExactly("GUIDANCE_BELOW_FLOOR");
        assertThat(passed.approvalAuthorityOwner()).isEqualTo("BC-04");
        assertThat(passed.observeOnly()).isTrue();
        assertThat(passed.grantsApproval()).isFalse();
        assertThat(passed.authorizesPrice()).isFalse();

        var placeholder = evaluator.buildObserveOnlyFact(above, MarginSource.PLACEHOLDER, LIMITS);
        assertThat(placeholder.authoritative()).isFalse();
        assertThat(placeholder.marginSourceLabel()).isEqualTo("placeholder-non-authoritative");
        assertThat(placeholder.marginFloorOutcome().proven()).isFalse();
    }

    private static PricingLineResult line(String id, String net) {
        return PricingLineResult.builder().productExternalId("SKU").quantity(1).listPrice(LIST)
                .unitPrice(bd(net)).finalPrice(bd(net)).metadata(Map.of("lineId", id)).build();
    }

    private static PricingResult pending(PricingLineResult... lines) {
        return PricingResult.builder().success(true).approvalState("PENDING").approvalTier("DEAL_DESK")
                .explanationCodes(List.of("MARGIN_BELOW_FLOOR")).lineResults(List.of(lines)).build();
    }

    private static CatalogOffer offer(String id, String price, LocalDate through) {
        return new CatalogOffer(id, "v1", "SKU", "USD", bd(price), null, true, false, AS_OF.minusDays(1), through);
    }

    private static final AdvisoryComparisonRequest QUOTE = new AdvisoryComparisonRequest(
            "buyer", "USD", 12, AS_OF, "quote", "NA", null,
            List.of(new PriceOptimizationRequest.Line("SKU", 1, null, null)));

    private static PriceAdvisoryComparisonService advisory(AdvisoryRankingProvider offline) {
        var execution = mock(PricingExecutionService.class);
        when(execution.simulate(any(PricingContext.class), any())).thenReturn(pending(line("primary", "72")));
        var customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("buyer")).thenReturn(Optional.of(
                Customer.builder().externalId("buyer").segment(CustomerSegment.MID_MARKET).build()));
        var costs = mock(CostBasisLookup.class);
        when(costs.find("SKU", AS_OF)).thenReturn(Optional.of(
                new UnitCost("SKU", "SEAT", COST, "USD", AS_OF, 1L, Map.of(CostComponent.DIRECT, COST))));
        var contracts = mock(ContractedPriceLookup.class);
        when(contracts.find("buyer", "SKU", "USD", AS_OF)).thenReturn(Optional.of(
                new ContractedPriceDto("base", "buyer", "SKU", "USD", bd("80"), AS_OF, null, "agr", CLOCK.instant())));
        EligibleOfferCatalog offers = (buyer, segment, skus, currency, date) -> List.of(
                offer("below-floor", "72", date.plusDays(1)), offer("expired", "95", date.minusDays(1)),
                offer("eligible", "80", date.plusDays(1)));
        return new PriceAdvisoryComparisonService(execution, customers, mock(GuidanceBandService.class), costs,
                contracts, new CommercialDiscountAndFloorEvaluator(), MarginSource.COST_BASIS, offers,
                (buyer, segment, sku, currency, date) -> Optional.of(LIMITS),
                (id, buyer) -> new TrustedQuoteMetadata(3, GUARANTEE), offline, CLOCK, true);
    }

    private static void assertPreserved(AdvisoryComparisonResult result) {
        assertThat(result.preservedCalculatedNetUnitPrice()).isEqualByComparingTo("72");
        assertThat(result.preservedApprovalState()).isEqualTo("PENDING");
        assertThat(result.preservedApprovalTier()).isEqualTo("DEAL_DESK");
        assertThat(result.preservedPriceGuaranteeEndsAt()).isEqualTo(GUARANTEE);
        assertThat(result.authorizesQuotedPrice()).isFalse();
        assertThat(result.clearsApprovalRequirement()).isFalse();
        assertThat(result.externalModelCallsMade()).isFalse();
    }

    @Test
    @DisplayName("DRG-1023 / DRG-440 A8 T18–T19 | Only current eligible offers rank, cost stays role-filtered")
    void rankedAlternativesCannotAuthorizeTheDiscount() {
        var service = advisory(input -> {
            assertThat(input.eligibleOffers()).extracting(CatalogOffer::offerId).containsExactly("eligible");
            return PriceAdvisoryComparisonService.defaultDeterministicOfflineProvider().rank(input);
        });
        TestCallers.signInUser("reviewer", "Admin");
        var admin = service.compare(QUOTE);
        assertThat(admin.status()).isEqualTo(AdvisoryStatus.RANKED);
        var discount = admin.observeOnlyMarginFact().discountBreakdown();
        assertThat(discount.totalReductionFromListPct()).isEqualByComparingTo("0.28");
        assertThat(discount.discretionaryDiscountPct()).isEqualByComparingTo("0.10");
        assertThat(admin.rankedAlternatives().getFirst().unitCost()).isEqualByComparingTo(COST);
        assertPreserved(admin);

        TestCallers.signInUser("seller", "CPQ.User");
        var revision = service.compareOnSeparateRevision(QUOTE);
        assertThat(revision.baseRevisionNumber()).isEqualTo(3);
        assertThat(revision.comparisonRevisionNumber()).isEqualTo(4);
        assertThat(revision.mutatedBaseRevision()).isFalse();
        var sales = revision.comparisonRevisionResult();
        assertPreserved(sales);
        assertThat(sales.costRedacted()).isTrue();
        assertThat(sales.observeOnlyMarginFact().marginPct()).isNull();
        assertThat(sales.rankedAlternatives()).singleElement().satisfies(offer -> {
            assertThat(offer.canonicalUnitPrice()).isEqualByComparingTo("80");
            assertThat(offer.authorizesPrice()).isFalse();
            assertThat(offer.unitCost()).isNull();
            assertThat(offer.marginFraction()).isNull();
            assertThat(offer.floorPrice()).isNull();
        });
    }

    @Test
    @DisplayName("DRG-440 A6.1 / A8 T19 | Timeout and stale advisory replay preserve quote terms")
    void advisoryFailurePreservesTheCalculatedQuote() {
        TestCallers.signInUser("seller", "CPQ.User");
        var timeout = advisory(input -> { throw new AdvisoryTimeoutException("timeout"); }).compare(QUOTE);
        var stale = advisory(input -> new ProviderRankingOutput(
                "offline", input.quoteRevision(), "obsolete-digest", List.of())).compare(QUOTE);
        assertThat(timeout.status()).isEqualTo(AdvisoryStatus.ADVISORY_TIMEOUT);
        assertThat(stale.status()).isEqualTo(AdvisoryStatus.STALE_ADVISORY_REPLAY);
        for (var result : List.of(timeout, stale)) {
            assertPreserved(result);
            assertThat(result.rankedAlternatives()).isEmpty();
        }
    }

    @Test
    @DisplayName("DRG-440 / DRG-1023 A10 T23 | Stored, pinned and current replay distinguish identical SKUs")
    void comparisonChangesOnlyTheSecondLineOnANewRevision() throws Exception {
        TestCallers.signInUser("reviewer", "Admin");
        var mapper = new ObjectMapper().findAndRegisterModules();
        var audits = mock(PricingAuditLogRepository.class);
        var execution = mock(PricingExecutionService.class);
        var replay = new CalculationReplayService(audits, execution, mapper);
        var items = List.of("primary", "expansion").stream().map(id -> PricingLineRequest.builder()
                .productExternalId("SKU").quantity(1).metadata(Map.of("lineId", id)).build()).toList();
        var context = PricingContext.builder().customerExternalId("buyer").quoteExternalId("quote")
                .currency("USD").pricingDate(AS_OF).durationInMonths(12).lineItems(items).build();
        var original = pending(line("primary", "80"), line("expansion", "72"));
        var trace = new CalculationTrace(CalculationTrace.CURRENT_VERSION, "a".repeat(64), "book-v1", "rules-v1",
                CLOCK.instant(), "Z", context, null, Map.of(), original);
        var encoded = new CalculationTraceCodec(mapper).encode(trace);
        var audit = PricingAuditLog.builder().id(42L).uuid("audit-42").customerExternalId("buyer")
                .quoteExternalId("quote").outputSnapshot(mapper.writeValueAsString(original))
                .calculationTrace(encoded.bytes()).traceStatus(TraceStatus.CAPTURED).traceSha256(encoded.sha256())
                .procedureVersion(trace.procedureVersion()).priceBookVersion(trace.priceBookVersion()).build();
        when(audits.findById(42L)).thenReturn(Optional.of(audit));

        var stored = replay.replay(42L, ReplayMode.STORED_EVIDENCE);
        assertThat(stored.outcome()).isEqualTo(ReplayOutcome.MATCH);
        assertThat(stored.sha256Verified()).isTrue();
        assertThat(stored.disambiguatedLineKeys()).containsExactly("0:SKU#primary", "1:SKU#expansion");
        verifyNoInteractions(execution);

        when(execution.replay(any())).thenReturn(
                new PricingExecutionService.ReplayedCalculation(original, trace.procedureVersion()));
        var pinned = replay.replay(42L, ReplayMode.PINNED_VERSION_REEVALUATION);
        assertThat(pinned.outcome()).isEqualTo(ReplayOutcome.MATCH);
        verify(execution).replay(argThat(snapshot -> "book-v1".equals(snapshot.priceBookVersion())
                && "rules-v1".equals(snapshot.procedureVersion()) && CLOCK.instant().equals(snapshot.pricedAt())));

        verify(execution, never()).simulate(any(PricingContext.class));
        when(execution.simulate(any(PricingContext.class)))
                .thenReturn(pending(line("primary", "80"), line("expansion", "85")));
        var current = replay.replay(42L, ReplayMode.CURRENT_CATALOG_COMPARISON);
        assertThat(current.outcome()).isEqualTo(ReplayOutcome.MISMATCH);
        assertThat(current.comparisonRevisionNumber()).isEqualTo(current.baseRevisionNumber() + 1);
        assertThat(current.mutatedRecordedAudit()).isFalse();
        assertThat(current.disambiguatedLineDifferences()).singleElement().satisfies(diff -> {
            assertThat(diff.lineKey()).isEqualTo("1:SKU#expansion");
            assertThat(diff.oldNet()).isEqualByComparingTo("72");
            assertThat(diff.newNet()).isEqualByComparingTo("85");
        });
        verify(audits, never()).save(any());
    }
}
