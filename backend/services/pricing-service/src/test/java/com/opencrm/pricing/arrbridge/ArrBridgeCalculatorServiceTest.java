package com.opencrm.pricing.arrbridge;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionBasis;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionCreditType;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingRequest;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingResponse;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditEntryInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditTransferInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.QuantityRoundingMode;
import com.opencrm.pricing.conversion.ConversionPricingService;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeComponents;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeEvaluationRequest;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeEvaluationResponse;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeLineInput;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeLineResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for DRG-575 {@link ArrBridgeCalculatorService}.
 */
@Tag("unit")
class ArrBridgeCalculatorServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-08T15:00:00Z");

    private ArrBridgeCalculatorService service;

    @BeforeEach
    void setUp() {
        service = new ArrBridgeCalculatorService(Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("computes 6 components with HALF_UP rounding residual in qtyEffect, excludes ONE_TIME/CREDIT/FEE, emits LIST_DISCOUNT_RESET, and never pushes CRM")
    void computesSixComponentsRoundingResidualExclusionsAndWarnings() {
        // Golden rounding case: p0=10.005, q0=3 -> base=30.02 (30.015 HALF_UP);
        // p1=11.005, q1=5 -> ending=55.03 (55.025 HALF_UP);
        // priceEffect=(11.005-10.005)*3=3.00; unadjusted qtyEffect=11.005*2=22.01;
        // residual=(55.03-30.02)-(3.00+22.01)=0.00; now test fractional residual case:
        // p0=0.335, q0=3 -> base=1.01 (1.005); p1=0.668, q1=5 -> ending=3.34 (3.340);
        // priceEffect=(0.668-0.335)*3=0.999 -> 1.00; unadjusted qtyEffect=0.668*2=1.336 -> 1.34;
        // sum without residual=1.01+1.00+1.34=3.35 != 3.34 -> residual -0.01 assigned to qtyEffect => 1.33!
        ArrBridgeLineInput roundedLine = new ArrBridgeLineInput(
                "L-ROUND", ArrBridgeLineKind.RECURRING, "USD", RenewalDisposition.RENEW,
                new BigDecimal("0.335"), new BigDecimal("3"),
                new BigDecimal("0.668"), new BigDecimal("5"),
                null, null, false, false, true, false);
        ArrBridgeLineInput crossSellLine = new ArrBridgeLineInput(
                "L-XSELL", ArrBridgeLineKind.RECURRING, "USD", RenewalDisposition.RENEW,
                null, null,
                new BigDecimal("250.00"), new BigDecimal("2"),
                null, null, false, true, false, false);
        ArrBridgeLineInput nonRenewLine = new ArrBridgeLineInput(
                "L-CHURN", ArrBridgeLineKind.RECURRING, "USD", RenewalDisposition.NON_RENEW,
                new BigDecimal("100.00"), new BigDecimal("4"),
                null, null,
                null, null, false, false, false, false);
        ArrBridgeLineInput oneTime = new ArrBridgeLineInput(
                "L-OT", ArrBridgeLineKind.ONE_TIME, "USD", null,
                null, null, new BigDecimal("999.00"), BigDecimal.ONE,
                null, null, false, false, false, false);
        ArrBridgeLineInput credit = new ArrBridgeLineInput(
                "L-CR", ArrBridgeLineKind.CREDIT, "USD", null,
                null, null, new BigDecimal("-50.00"), BigDecimal.ONE,
                null, null, false, false, false, false);
        ArrBridgeLineInput fee = new ArrBridgeLineInput(
                "L-FEE", ArrBridgeLineKind.FEE, "USD", null,
                null, null, new BigDecimal("75.00"), BigDecimal.ONE,
                null, null, false, false, false, false);

        ArrBridgeEvaluationResponse resp = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.RENEWAL, "USD", List.of("POL-575-v1"), Map.of(), false,
                List.of(roundedLine, crossSellLine, nonRenewLine, oneTime, credit, fee)));

        assertThat(resp.crmPushPerformed()).isFalse();
        assertThat(resp.computedAt()).isEqualTo(FIXED_NOW);
        assertThat(resp.pricingWarnings()).containsExactly(ArrBridgeCalculatorService.LIST_DISCOUNT_RESET_WARNING);

        ArrBridgeComponents roundBridge = resp.lineResults().get(0).bridge();
        assertThat(roundBridge.base()).isEqualByComparingTo("1.01");
        assertThat(roundBridge.priceEffect()).isEqualByComparingTo("1.00");
        assertThat(roundBridge.qtyEffect()).isEqualByComparingTo("1.33"); // -0.01 residual absorbed in qtyEffect
        assertThat(roundBridge.endingArr()).isEqualByComparingTo("3.34");
        assertReconciles(roundBridge);

        assertThat(resp.lineResults().get(1).bridge().crossSell()).isEqualByComparingTo("500.00");
        assertThat(resp.lineResults().get(2).bridge().churn()).isEqualByComparingTo("-400.00");

        // ONE_TIME, CREDIT, FEE all contribute 0.00
        for (int i = 3; i <= 5; i++) {
            ArrBridgeComponents zero = resp.lineResults().get(i).bridge();
            assertThat(zero.base()).isEqualByComparingTo("0.00");
            assertThat(zero.endingArr()).isEqualByComparingTo("0.00");
        }

        assertThat(resp.rollup()).isNotNull();
        assertReconciles(resp.rollup());
    }

    @Test
    @DisplayName("REPLACE requires pinned replacedQuantityMap; missing map returns null bridge with REPLACE_QUANTITY_MAP_REQUIRED")
    void replaceRequiresPinnedQuantityMap() {
        ArrBridgeLineInput replaceLine = new ArrBridgeLineInput(
                "L-REP", ArrBridgeLineKind.RECURRING, "USD", RenewalDisposition.REPLACE,
                new BigDecimal("100.00"), new BigDecimal("10"),
                new BigDecimal("60.00"), new BigDecimal("25"),
                null, null, false, false, false, false);

        // Missing map -> null bridge + REPLACE_QUANTITY_MAP_REQUIRED
        ArrBridgeEvaluationResponse missing = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.RENEWAL, "USD", List.of(), Map.of(), false, List.of(replaceLine)));
        assertThat(missing.lineResults().get(0).bridge()).isNull();
        assertThat(missing.lineResults().get(0).uncomputedReason())
                .isEqualTo(ArrBridgeCalculatorService.REPLACE_QUANTITY_MAP_REQUIRED);
        assertThat(missing.rollup()).isNull();
        assertThat(missing.uncomputedReason()).isEqualTo(ArrBridgeCalculatorService.REPLACE_QUANTITY_MAP_REQUIRED);

        // Pinned map: 10 old seats map to 20 new units (base=1000, normalized p0=50 -> p1=60: priceEffect=+200, qtyEffect=60*5=+300, ending=1500)
        ArrBridgeEvaluationResponse mapped = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.RENEWAL, "USD", List.of(), Map.of("L-REP", new BigDecimal("20")), false,
                List.of(replaceLine)));
        ArrBridgeComponents b = mapped.lineResults().get(0).bridge();
        assertThat(b.base()).isEqualByComparingTo("1000.00");
        assertThat(b.priceEffect()).isEqualByComparingTo("200.00");
        assertThat(b.qtyEffect()).isEqualByComparingTo("300.00");
        assertThat(b.endingArr()).isEqualByComparingTo("1500.00");
        assertReconciles(b);
    }

    @Test
    @DisplayName("CONVERSION anchors C2-D arriving SaaS delta in conversion, rejects mixed currency 422, and invalidates on post-compute override")
    void conversionMixedCurrencyAndOverrideInvalidation() {
        // C2-D conversion: arriving SaaS anchor carries prior recurring maintenance ARR=2000, new SaaS ARR=3200 -> conversion=+1200; retiring source line contributes 0
        ArrBridgeLineInput anchor = new ArrBridgeLineInput(
                "L-SAAS-C2D", ArrBridgeLineKind.RECURRING, "EUR", null,
                null, null, null, null,
                new BigDecimal("2000.00"), new BigDecimal("3200.00"),
                true, false, false, false);
        ArrBridgeLineInput sourceMaint = new ArrBridgeLineInput(
                "L-MAINT-SRC", ArrBridgeLineKind.RECURRING, "EUR", null,
                new BigDecimal("2000.00"), BigDecimal.ONE, null, null,
                null, null, false, false, false, false);

        ArrBridgeEvaluationResponse conv = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.CONVERSION, "EUR", List.of("POL-CONV-1"), Map.of(), false,
                List.of(anchor, sourceMaint)));
        assertThat(conv.rollup().base()).isEqualByComparingTo("2000.00");
        assertThat(conv.rollup().conversion()).isEqualByComparingTo("1200.00");
        assertThat(conv.rollup().churn()).isEqualByComparingTo("0.00");
        assertThat(conv.rollup().endingArr()).isEqualByComparingTo("3200.00");
        assertReconciles(conv.rollup());

        // Override invalidation -> null bridge + OVERRIDE_RECOMPUTE_REQUIRED
        ArrBridgeEvaluationResponse invalidated = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.CONVERSION, "EUR", List.of(), Map.of(), true, List.of(anchor)));
        ArrBridgeLineResult invLine = invalidated.lineResults().get(0);
        assertThat(invLine.bridge()).isNull();
        assertThat(invLine.uncomputedReason()).isEqualTo(ArrBridgeCalculatorService.OVERRIDE_RECOMPUTE_REQUIRED);
        assertThat(invalidated.rollup()).isNull();

        // Mixed currency -> 422 MIXED_CURRENCY_AGGREGATION
        ArrBridgeLineInput usdLine = new ArrBridgeLineInput(
                "L-USD", ArrBridgeLineKind.RECURRING, "USD", null,
                new BigDecimal("100.00"), BigDecimal.ONE, new BigDecimal("110.00"), BigDecimal.ONE,
                null, null, false, false, false, false);
        ArrBridgeLineInput eurLine = new ArrBridgeLineInput(
                "L-EUR", ArrBridgeLineKind.RECURRING, "EUR", null,
                new BigDecimal("100.00"), BigDecimal.ONE, new BigDecimal("110.00"), BigDecimal.ONE,
                null, null, false, false, false, false);

        assertThatThrownBy(() -> service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.AMENDMENT, null, List.of(), Map.of(), false, List.of(usdLine, eurLine))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(ArrBridgeCalculatorService.MIXED_CURRENCY_AGGREGATION);
                });
    }

    // ---------------------------------------------------------------- DRG-575 / W69.3a (Dec 11 amendment)

    private static ArrBridgeLineInput conversionLine(String ref, ArrBridgeLineKind kind, String currency,
                                                     RenewalDisposition disposition,
                                                     String p0, String q0, String p1, String q1,
                                                     String priorOverride, String newOverride,
                                                     boolean anchor, Boolean continuing) {
        return new ArrBridgeLineInput(ref, kind, currency, disposition,
                dec(p0), dec(q0), dec(p1), dec(q1), dec(priorOverride), dec(newOverride),
                anchor, false, false, false, continuing);
    }

    private static BigDecimal dec(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    /** The Loop 6 fixture from PricingA9SettlementAcceptanceTest (T21/T22), evaluated by the real conversion service. */
    private static ConversionPricingResponse loop6Conversion() {
        return new ConversionPricingService().evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 12, 15), ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"), new BigDecimal("1.6"), QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("20000.00"), new BigDecimal("2.5"), null, null,
                List.of(
                        new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "Unused Prepaid Maintenance",
                                new BigDecimal("5000.00"), null, null, null, "CRED-PREPAID-5000"),
                        new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "Perpetual Trade-In",
                                null, new BigDecimal("10000.00"), new BigDecimal("40"), new BigDecimal("3500.00"),
                                "CRED-TRADEIN-3500")),
                true,
                new CreditTransferInput("CONTRACT-ONPREM-1", "CONTRACT-SAAS-1", LocalDate.of(2027, 6, 30))));
    }

    @Test
    @DisplayName("A9 link: authoritative 50,000 recurring output feeds the single SaaS anchor -> base 20,000, conversion +30,000, ending 50,000; source, licence, fee and credits excluded; zero churn/cross-sell")
    void conversionResultFeedsTheSingleAnchorWithoutDoubleCounting() {
        ConversionPricingResponse conversion = loop6Conversion();
        // The bridge consumes the authoritative recurring amount, never the cash-due or the displayed 12 x monthly figure.
        assertThat(conversion.ongoingRecurringAnnualAmount()).isEqualByComparingTo("50000.00");
        assertThat(conversion.netConversionAmount()).isEqualByComparingTo("41500.00");
        assertThat(conversion.displayedMonthlyAnnualizedTotal()).isEqualByComparingTo("49996.80");
        assertThat(conversion.displayToAuthoritativeReconciliationDelta()).isEqualByComparingTo("3.20");

        ArrBridgeLineInput anchor = conversionLine("L-SAAS", ArrBridgeLineKind.RECURRING, "USD", null,
                null, null, null, null, "20000.00", conversion.ongoingRecurringAnnualAmount().toPlainString(),
                true, null);
        ArrBridgeLineInput retiringMaintenance = conversionLine("L-MAINT-SRC", ArrBridgeLineKind.RECURRING, "USD",
                null, "20000.00", "1", null, null, null, null, false, null);
        ArrBridgeLineInput retiringByEvidence = conversionLine("L-MAINT-SRC-2", ArrBridgeLineKind.RECURRING, "USD",
                null, "20000.00", "1", null, null, null, null, false, false);
        ArrBridgeLineInput licence = conversionLine("L-LICENCE", ArrBridgeLineKind.ONE_TIME, "USD", null,
                null, null, "100000.00", "1", null, null, false, null);
        ArrBridgeLineInput fee = conversionLine("L-FEE", ArrBridgeLineKind.FEE, "USD", null,
                null, null, "750.00", "1", null, null, false, null);
        ArrBridgeLineInput prepaidCredit = conversionLine("L-CR-PREPAID", ArrBridgeLineKind.CREDIT, "USD", null,
                null, null, "-5000.00", "1", null, null, false, null);
        ArrBridgeLineInput tradeInCredit = conversionLine("L-CR-TRADEIN", ArrBridgeLineKind.CREDIT, "USD", null,
                null, null, "-3500.00", "1", null, null, false, null);

        ArrBridgeEvaluationResponse resp = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.CONVERSION, "USD", List.of("POL-A9-1"), Map.of(), false,
                List.of(anchor, retiringMaintenance, retiringByEvidence, licence, fee, prepaidCredit, tradeInCredit)));

        ArrBridgeComponents rollup = resp.rollup();
        assertThat(rollup.base()).isEqualByComparingTo("20000.00");
        assertThat(rollup.conversion()).isEqualByComparingTo("30000.00");
        assertThat(rollup.endingArr()).isEqualByComparingTo("50000.00");
        assertThat(rollup.churn()).isEqualByComparingTo("0.00");
        assertThat(rollup.crossSell()).isEqualByComparingTo("0.00");
        assertThat(rollup.priceEffect()).isEqualByComparingTo("0.00");
        assertThat(rollup.qtyEffect()).isEqualByComparingTo("0.00");
        assertReconciles(rollup);
        // Only the anchor carries a base: no duplicate base from the retiring sources.
        assertThat(resp.lineResults()).filteredOn(r -> r.bridge().base().signum() != 0)
                .extracting(ArrBridgeLineResult::lineRef).containsExactly("L-SAAS");
        // Cash due (41,500) and the display figure (49,996.80) never become ARR.
        assertThat(rollup.endingArr()).isNotEqualByComparingTo(conversion.netConversionAmount());
        assertThat(rollup.endingArr()).isNotEqualByComparingTo(conversion.displayedMonthlyAnnualizedTotal());
        assertThat(resp.crmPushPerformed()).isFalse();
    }

    @Test
    @DisplayName("A continuing recurring line in a conversion keeps price and quantity effects (10@100 -> 12@108: +80 / +216) and leaves the anchor's conversion unchanged")
    void continuingRecurringLineKeepsItsOwnPriceAndQuantityEffects() {
        ArrBridgeLineInput anchor = conversionLine("L-SAAS", ArrBridgeLineKind.RECURRING, "USD", null,
                null, null, null, null, "20000.00", "50000.00", true, null);
        ArrBridgeLineInput continuing = conversionLine("L-SUPPORT", ArrBridgeLineKind.RECURRING, "USD", null,
                "100", "10", "108", "12", null, null, false, true);

        ArrBridgeEvaluationResponse resp = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.CONVERSION, "USD", List.of(), Map.of(), false, List.of(anchor, continuing)));

        ArrBridgeComponents anchorBridge = resp.lineResults().get(0).bridge();
        assertThat(anchorBridge.conversion()).isEqualByComparingTo("30000.00");
        assertThat(anchorBridge.priceEffect()).isEqualByComparingTo("0.00");
        assertThat(anchorBridge.qtyEffect()).isEqualByComparingTo("0.00");

        ArrBridgeComponents line = resp.lineResults().get(1).bridge();
        assertThat(line.base()).isEqualByComparingTo("1000.00");
        assertThat(line.priceEffect()).isEqualByComparingTo("80.00");
        assertThat(line.qtyEffect()).isEqualByComparingTo("216.00");
        assertThat(line.endingArr()).isEqualByComparingTo("1296.00");
        assertThat(line.conversion()).isEqualByComparingTo("0.00");
        assertThat(line.churn()).isEqualByComparingTo("0.00");
        assertReconciles(anchorBridge);
        assertReconciles(line);

        ArrBridgeComponents rollup = resp.rollup();
        assertThat(rollup.base()).isEqualByComparingTo("21000.00");
        assertThat(rollup.priceEffect()).isEqualByComparingTo("80.00");
        assertThat(rollup.qtyEffect()).isEqualByComparingTo("216.00");
        assertThat(rollup.conversion()).isEqualByComparingTo("30000.00");
        assertThat(rollup.endingArr()).isEqualByComparingTo("51296.00");
        assertReconciles(rollup);
    }

    @Test
    @DisplayName("Explicit evidence decides: the same recurring line is zero when retiring (absent/false) and counted when continuing (true); NON_RENEW still churns")
    void retiredAndContinuingConversionLinesAreSeparatedByExplicitEvidence() {
        BigDecimal[] endings = new BigDecimal[3];
        Boolean[] evidence = {null, false, true};
        for (int i = 0; i < evidence.length; i++) {
            ArrBridgeLineInput line = conversionLine("L-X", ArrBridgeLineKind.RECURRING, "USD", null,
                    "100", "10", "108", "12", null, null, false, evidence[i]);
            endings[i] = service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION, "USD",
                    List.of(), Map.of(), false, List.of(line))).rollup().endingArr();
        }
        assertThat(endings[0]).isEqualByComparingTo("0.00");
        assertThat(endings[1]).isEqualByComparingTo("0.00");
        assertThat(endings[2]).isEqualByComparingTo("1296.00");

        ArrBridgeLineInput nonRenew = conversionLine("L-GONE", ArrBridgeLineKind.RECURRING, "USD",
                RenewalDisposition.NON_RENEW, "100", "4", null, null, null, null, false, null);
        ArrBridgeComponents churn = service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION,
                "USD", List.of(), Map.of(), false, List.of(nonRenew))).rollup();
        assertThat(churn.churn()).isEqualByComparingTo("-400.00");
    }

    @Test
    @DisplayName("An anchor that is also marked continuing is contradictory evidence -> 422 VALIDATION_ERROR")
    void anchorCannotAlsoBeContinuing() {
        ArrBridgeLineInput both = conversionLine("L-BOTH", ArrBridgeLineKind.RECURRING, "USD", null,
                null, null, null, null, "20000.00", "50000.00", true, true);
        assertThatThrownBy(() -> service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION,
                "USD", List.of(), Map.of(), false, List.of(both))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(ArrBridgeCalculatorService.VALIDATION_ERROR);
                });
    }

    @Test
    @DisplayName("Scenario 4 rollup (arr-bridge.md:57-62): price +11,560, cross-sell +16,200, churn -3,000, net +24,760, reconciled per line and in aggregate")
    void scenario4RollupReconcilesPerLineAndInAggregate() {
        List<ArrBridgeLineInput> lines = List.of(
                renewal("L-ANALYTICS", "96000", "1", "102720", "1", false, false),
                renewal("L-AI-ASSIST", "10000", "1", "10840", "1", false, false),
                renewal("L-DATA-CATALOG", null, null, "16200", "1", true, false),
                renewal("L-MAINTENANCE", "20000", "1", "22000", "1", false, false),
                renewal("L-REPORTING", "28000", "1", "30000", "1", false, true),
                new ArrBridgeLineInput("L-LEGACY-CONNECTOR", ArrBridgeLineKind.RECURRING, "USD",
                        RenewalDisposition.NON_RENEW, dec("3000"), dec("1"), null, null,
                        null, null, false, false, false, false));

        ArrBridgeEvaluationResponse resp = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.RENEWAL, "USD", List.of("POL-S4"), Map.of(), false, lines));

        resp.lineResults().forEach(r -> assertReconciles(r.bridge()));
        ArrBridgeComponents rollup = resp.rollup();
        assertThat(rollup.priceEffect()).isEqualByComparingTo("11560.00");
        assertThat(rollup.crossSell()).isEqualByComparingTo("16200.00");
        assertThat(rollup.churn()).isEqualByComparingTo("-3000.00");
        assertThat(rollup.qtyEffect()).isEqualByComparingTo("0.00");
        assertThat(rollup.conversion()).isEqualByComparingTo("0.00");
        assertThat(rollup.endingArr().subtract(rollup.base())).isEqualByComparingTo("24760.00");
        assertReconciles(rollup);
        assertThat(resp.pricingWarnings()).containsExactly(ArrBridgeCalculatorService.LIST_DISCOUNT_RESET_WARNING);
    }

    private static ArrBridgeLineInput renewal(String ref, String p0, String q0, String p1, String q1,
                                              boolean newProduct, boolean listReset) {
        return new ArrBridgeLineInput(ref, ArrBridgeLineKind.RECURRING, "USD", RenewalDisposition.RENEW,
                dec(p0), dec(q0), dec(p1), dec(q1), null, null, false, newProduct, listReset, false);
    }

    @Test
    @DisplayName("ISO minor units: JPY 0, USD 2, KWD 3 with HALF_UP; residual goes to qtyEffect; zero components carry the currency scale")
    void roundsToIsoMinorUnitsAndAssignsResidualToQuantityEffect() {
        // JPY (0 digits): base 0.5 -> 1, ending 2.8 -> 3, priceEffect 0.9 -> 1, qty residual 1
        ArrBridgeComponents jpy = oneRenewal("JPY", "0.5", "1", "1.4", "2");
        assertThat(jpy.base().toPlainString()).isEqualTo("1");
        assertThat(jpy.priceEffect().toPlainString()).isEqualTo("1");
        assertThat(jpy.qtyEffect().toPlainString()).isEqualTo("1");
        assertThat(jpy.endingArr().toPlainString()).isEqualTo("3");
        assertThat(jpy.crossSell().toPlainString()).isEqualTo("0");
        assertReconciles(jpy);

        // USD (2 digits) is unchanged
        ArrBridgeComponents usd = oneRenewal("USD", "0.335", "3", "0.668", "5");
        assertThat(usd.base().toPlainString()).isEqualTo("1.01");
        assertThat(usd.endingArr().toPlainString()).isEqualTo("3.34");
        assertThat(usd.crossSell().toPlainString()).isEqualTo("0.00");
        assertReconciles(usd);

        // KWD (3 digits): 1.2345 -> 1.235 and 1.2355 -> 1.236 under HALF_UP
        ArrBridgeComponents kwd = oneRenewal("KWD", "1.2345", "1", "1.2355", "1");
        assertThat(kwd.base().toPlainString()).isEqualTo("1.235");
        assertThat(kwd.endingArr().toPlainString()).isEqualTo("1.236");
        assertThat(kwd.priceEffect().toPlainString()).isEqualTo("0.001");
        assertThat(kwd.qtyEffect().toPlainString()).isEqualTo("0.000");
        assertThat(kwd.churn().toPlainString()).isEqualTo("0.000");
        assertReconciles(kwd);
    }

    private ArrBridgeComponents oneRenewal(String currency, String p0, String q0, String p1, String q1) {
        ArrBridgeLineInput line = new ArrBridgeLineInput("L-ISO", ArrBridgeLineKind.RECURRING, currency,
                RenewalDisposition.RENEW, dec(p0), dec(q0), dec(p1), dec(q1), null, null, false, false, false, false);
        return service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.RENEWAL, currency, List.of(),
                Map.of(), false, List.of(line))).rollup();
    }

    @Test
    @DisplayName("A syntactically valid but non-ISO or minor-unit-less currency is a 422 VALIDATION_ERROR, never a 500")
    void unknownIsoCurrencyIsRefusedAsValidationError() {
        for (String code : List.of("ZZZ", "XXX")) {
            ArrBridgeLineInput line = new ArrBridgeLineInput("L-BAD", ArrBridgeLineKind.RECURRING, code,
                    RenewalDisposition.RENEW, dec("1"), dec("1"), dec("2"), dec("1"), null, null,
                    false, false, false, false);
            assertThatThrownBy(() -> service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.RENEWAL,
                    code, List.of(), Map.of(), false, List.of(line))))
                    .as(code)
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(ex.getErrorCode()).isEqualTo(ArrBridgeCalculatorService.VALIDATION_ERROR);
                    });
        }
    }

    @Test
    @DisplayName("Request binding (the module's Jackson 3 mapper): legacy JSON without continuingRecurring binds to null and stays a retiring zero; explicit true/false bind and take effect")
    void requestBindingAcceptsLegacyAndExplicitContinuingEvidence() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        String template = """
                {"lineRef":"L-1","lineKind":"RECURRING","currencyCode":"USD","priorAnnualizedUnitPrice":100,
                 "priorQuantity":10,"newAnnualizedUnitPrice":108,"newQuantity":12,"conversionAnchor":false%s}
                """;
        ArrBridgeLineInput legacy = json.readValue(template.formatted(""), ArrBridgeLineInput.class);
        ArrBridgeLineInput explicitTrue = json.readValue(template.formatted(",\"continuingRecurring\":true"),
                ArrBridgeLineInput.class);
        ArrBridgeLineInput explicitFalse = json.readValue(template.formatted(",\"continuingRecurring\":false"),
                ArrBridgeLineInput.class);
        assertThat(legacy.continuingRecurring()).isNull();
        assertThat(explicitTrue.continuingRecurring()).isTrue();
        assertThat(explicitFalse.continuingRecurring()).isFalse();

        assertThat(conversionEnding(legacy)).isEqualByComparingTo("0.00");
        assertThat(conversionEnding(explicitFalse)).isEqualByComparingTo("0.00");
        assertThat(conversionEnding(explicitTrue)).isEqualByComparingTo("1296.00");
    }

    private BigDecimal conversionEnding(ArrBridgeLineInput line) {
        return service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION, "USD", List.of(),
                Map.of(), false, List.of(line))).rollup().endingArr();
    }

    @Test
    @DisplayName("Existing guards still hold for a continuing line: an override after compute invalidates it, and it cannot mix currencies")
    void continuingEvidenceDoesNotWeakenExistingGuards() {
        ArrBridgeLineInput continuing = conversionLine("L-C", ArrBridgeLineKind.RECURRING, "USD", null,
                "100", "10", "108", "12", null, null, false, true);
        ArrBridgeEvaluationResponse invalidated = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.CONVERSION, "USD", List.of(), Map.of(), true, List.of(continuing)));
        assertThat(invalidated.lineResults().get(0).bridge()).isNull();
        assertThat(invalidated.lineResults().get(0).uncomputedReason())
                .isEqualTo(ArrBridgeCalculatorService.OVERRIDE_RECOMPUTE_REQUIRED);

        ArrBridgeLineInput eur = conversionLine("L-E", ArrBridgeLineKind.RECURRING, "EUR", null,
                "100", "10", "108", "12", null, null, false, true);
        assertThatThrownBy(() -> service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION,
                null, List.of(), Map.of(), false, List.of(continuing, eur))))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ArrBridgeCalculatorService.MIXED_CURRENCY_AGGREGATION));
    }

    @Test
    @DisplayName("Currency scale holds on every conversion path (JPY 0, KWD 3): anchor, continuing, retiring zero, NON_RENEW churn, one-time, rollup")
    void conversionPathsCarryTheCurrencyScale() {
        ArrBridgeEvaluationResponse jpy = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.CONVERSION, "JPY", List.of(), Map.of(), false, List.of(
                conversionLine("A", ArrBridgeLineKind.RECURRING, "JPY", null, null, null, null, null,
                        "2000000", "5000000", true, null),
                conversionLine("C", ArrBridgeLineKind.RECURRING, "JPY", null, "100", "10", "108", "12",
                        null, null, false, true),
                conversionLine("R", ArrBridgeLineKind.RECURRING, "JPY", null, "9", "9", null, null,
                        null, null, false, null),
                conversionLine("N", ArrBridgeLineKind.RECURRING, "JPY", RenewalDisposition.NON_RENEW, "50", "2",
                        null, null, null, null, false, null),
                conversionLine("O", ArrBridgeLineKind.ONE_TIME, "JPY", null, null, null, "10", "1",
                        null, null, false, null))));
        jpy.lineResults().forEach(r -> {
            ArrBridgeComponents c = r.bridge();
            assertThat(c.base().scale()).as(r.lineRef() + " base").isZero();
            assertThat(c.conversion().scale()).as(r.lineRef() + " conversion").isZero();
            assertThat(c.churn().scale()).as(r.lineRef() + " churn").isZero();
            assertThat(c.endingArr().scale()).as(r.lineRef() + " ending").isZero();
            assertReconciles(c);
        });
        assertThat(jpy.rollup().conversion().toPlainString()).isEqualTo("3000000");
        assertThat(jpy.rollup().churn().toPlainString()).isEqualTo("-100");
        assertThat(jpy.rollup().priceEffect().toPlainString()).isEqualTo("80");
        assertThat(jpy.rollup().qtyEffect().toPlainString()).isEqualTo("216");
        assertReconciles(jpy.rollup());

        ArrBridgeComponents kwd = service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION,
                "KWD", List.of(), Map.of(), false, List.of(
                conversionLine("A", ArrBridgeLineKind.RECURRING, "KWD", null, null, null, null, null,
                        "1000.1235", "2500.5", true, null)))).rollup();
        assertThat(kwd.base().toPlainString()).isEqualTo("1000.124");
        assertThat(kwd.endingArr().toPlainString()).isEqualTo("2500.500");
        assertThat(kwd.conversion().toPlainString()).isEqualTo("1500.376");
        assertThat(kwd.churn().toPlainString()).isEqualTo("0.000");
        assertReconciles(kwd);
    }

    @Test
    @DisplayName("Currency codes are exact: lower-case is refused 422; surrounding whitespace is trimmed and not a false mixed-currency error")
    void currencyCodeIsExactAfterTrimming() {
        ArrBridgeLineInput lower = new ArrBridgeLineInput("L-LOW", ArrBridgeLineKind.RECURRING, "usd",
                RenewalDisposition.RENEW, dec("1"), dec("1"), dec("2"), dec("1"), null, null, false, false, false, false);
        assertThatThrownBy(() -> service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.RENEWAL, null,
                List.of(), Map.of(), false, List.of(lower))))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ArrBridgeCalculatorService.VALIDATION_ERROR));

        ArrBridgeLineInput padded = new ArrBridgeLineInput("L-PAD", ArrBridgeLineKind.RECURRING, " USD ",
                RenewalDisposition.RENEW, dec("1"), dec("1"), dec("2"), dec("1"), null, null, false, false, false, false);
        ArrBridgeEvaluationResponse resp = service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.RENEWAL,
                "USD", List.of(), Map.of(), false, List.of(padded)));
        assertThat(resp.currencyCode()).isEqualTo("USD");
        assertThat(resp.rollup().priceEffect()).isEqualByComparingTo("1.00");
    }

    // ------------------------------------------------ W69.3a rework (CHANGES_REQUESTED at 74164faf3)

    private static ArrBridgeLineInput continuing(String p0, String q0, String p1, String q1,
                                                 String priorOverride, String newOverride, boolean newProduct) {
        return new ArrBridgeLineInput("L-CONT", ArrBridgeLineKind.RECURRING, "USD", null,
                dec(p0), dec(q0), dec(p1), dec(q1), dec(priorOverride), dec(newOverride),
                false, newProduct, false, false, true);
    }

    private ArrBridgeEvaluationResponse convert(ArrBridgeLineInput... lines) {
        return service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION, "USD", List.of(),
                Map.of(), false, List.of(lines)));
    }

    @Test
    @DisplayName("continuingRecurring=true with newProduct=true is contradictory (a continuing line was already held): 422, never a 1,296 cross-sell that drops the prior 1,000")
    void continuingAndNewProductAreRejected() {
        ArrBridgeLineInput both = continuing("100", "10", "108", "12", null, null, true);
        assertThatThrownBy(() -> convert(both))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("VALIDATION_ERROR");
                    assertThat(ex.getMessage()).contains("L-CONT");
                });
    }

    @Test
    @DisplayName("A continuing line with only ARR overrides (1,000 -> 1,296) is uncomputed with CONTINUING_INPUTS_REQUIRED, not an all-zero bridge; the rollup is withheld")
    void continuingWithOnlyOverridesIsUncomputedNotAllZero() {
        ArrBridgeEvaluationResponse resp = convert(continuing(null, null, null, null, "1000", "1296", false));
        ArrBridgeLineResult line = resp.lineResults().get(0);
        assertThat(line.bridge()).isNull();
        assertThat(line.uncomputedReason()).isEqualTo("CONTINUING_INPUTS_REQUIRED");
        assertThat(resp.rollup()).isNull();
        assertThat(resp.uncomputedReason()).isEqualTo("CONTINUING_INPUTS_REQUIRED");
        assertThat(resp.crmPushPerformed()).isFalse();
    }

    @Test
    @DisplayName("Each missing price/quantity input is insufficient (null is not zero), including a half-supplied prior or new side")
    void everyMissingContinuingInputIsInsufficient() {
        List<ArrBridgeLineInput> partial = List.of(
                continuing(null, "10", "108", "12", null, null, false),
                continuing("100", null, "108", "12", null, null, false),
                continuing("100", "10", null, "12", null, null, false),
                continuing("100", "10", "108", null, null, null, false),
                continuing("100", "10", null, null, null, null, false),
                continuing(null, null, "108", "12", "1000", null, false));
        for (ArrBridgeLineInput input : partial) {
            ArrBridgeLineResult line = convert(input).lineResults().get(0);
            assertThat(line.bridge()).as(input.toString()).isNull();
            assertThat(line.uncomputedReason()).as(input.toString()).isEqualTo("CONTINUING_INPUTS_REQUIRED");
        }
    }

    @Test
    @DisplayName("Overrides that disagree with price x quantity are uncomputed CONTINUING_OVERRIDE_CONFLICT; overrides that agree (after ISO rounding) are accepted")
    void conflictingContinuingOverridesAreUncomputedAndAgreeingOnesPass() {
        assertThat(convert(continuing("100", "10", "108", "12", "999", null, false)).lineResults().get(0))
                .satisfies(r -> {
                    assertThat(r.bridge()).isNull();
                    assertThat(r.uncomputedReason()).isEqualTo("CONTINUING_OVERRIDE_CONFLICT");
                });
        assertThat(convert(continuing("100", "10", "108", "12", null, "1300", false)).lineResults().get(0))
                .satisfies(r -> {
                    assertThat(r.bridge()).isNull();
                    assertThat(r.uncomputedReason()).isEqualTo("CONTINUING_OVERRIDE_CONFLICT");
                });

        ArrBridgeComponents ok = convert(continuing("100", "10", "108", "12", "1000.00", "1296", false))
                .lineResults().get(0).bridge();
        assertThat(ok.base()).isEqualByComparingTo("1000.00");
        assertThat(ok.priceEffect()).isEqualByComparingTo("80.00");
        assertThat(ok.qtyEffect()).isEqualByComparingTo("216.00");
        assertThat(ok.endingArr()).isEqualByComparingTo("1296.00");
        assertReconciles(ok);
    }

    @Test
    @DisplayName("Valid explicit zeroes are not 'missing': a line ending at quantity 0, a free new price, a zero prior and zero overrides all compute and reconcile")
    void explicitZeroesAreValidContinuingInputs() {
        ArrBridgeComponents ended = convert(continuing("100", "10", "100", "0", "1000", "0", false))
                .lineResults().get(0).bridge();
        assertThat(ended.base()).isEqualByComparingTo("1000.00");
        assertThat(ended.endingArr()).isEqualByComparingTo("0.00");
        assertThat(ended.priceEffect()).isEqualByComparingTo("0.00");
        assertThat(ended.qtyEffect()).isEqualByComparingTo("-1000.00");
        assertThat(ended.churn()).isEqualByComparingTo("0.00");
        assertReconciles(ended);

        ArrBridgeComponents free = convert(continuing("100", "10", "0", "10", null, null, false))
                .lineResults().get(0).bridge();
        assertThat(free.priceEffect()).isEqualByComparingTo("-1000.00");
        assertThat(free.endingArr()).isEqualByComparingTo("0.00");
        assertReconciles(free);

        ArrBridgeComponents fromZero = convert(continuing("0", "0", "108", "12", "0", "1296", false))
                .lineResults().get(0).bridge();
        assertThat(fromZero.base()).isEqualByComparingTo("0.00");
        assertThat(fromZero.endingArr()).isEqualByComparingTo("1296.00");
        assertReconciles(fromZero);
    }

    @Test
    @DisplayName("One uncomputed continuing line withholds the rollup, so a partial conversion total is never presented; the anchor line itself still computes")
    void uncomputedContinuingLineWithholdsTheRollup() {
        ArrBridgeLineInput anchor = conversionLine("L-SAAS", ArrBridgeLineKind.RECURRING, "USD", null,
                null, null, null, null, "20000.00", "50000.00", true, null);
        ArrBridgeEvaluationResponse resp = convert(anchor, continuing(null, null, null, null, "1000", "1296", false));
        assertThat(resp.lineResults().get(0).bridge().conversion()).isEqualByComparingTo("30000.00");
        assertThat(resp.lineResults().get(1).bridge()).isNull();
        assertThat(resp.rollup()).isNull();
        assertThat(resp.uncomputedReason()).isEqualTo("CONTINUING_INPUTS_REQUIRED");
    }

    // ------------------------------------------------ W69.3a rework 2 (CHANGES_REQUESTED at 3a6765707)

    private static ArrBridgeLineInput withDisposition(RenewalDisposition disposition, Boolean continuingFlag,
                                                      String p0, String q0, String p1, String q1) {
        return new ArrBridgeLineInput("L-DISP", ArrBridgeLineKind.RECURRING, "USD", disposition,
                dec(p0), dec(q0), dec(p1), dec(q1), null, null, false, false, false, false, continuingFlag);
    }

    @Test
    @DisplayName("Conversion + continuingRecurring=true + any non-null renewalDisposition is 422 INVALID_RENEWAL_DISPOSITION before churn or standard maths: REPLACE with and without the pinned map, NON_RENEW (complete or missing inputs), RENEW")
    void continuingConversionRejectsEveryRenewalDisposition() {
        assertContinuingDispositionRejected("REPLACE unmapped", RenewalDisposition.REPLACE,
                new String[] {"100", "10", "60", "25"}, Map.of());
        assertContinuingDispositionRejected("REPLACE mapped", RenewalDisposition.REPLACE,
                new String[] {"100", "10", "60", "25"}, Map.of("L-DISP", new BigDecimal("20")));
        assertContinuingDispositionRejected("NON_RENEW complete inputs", RenewalDisposition.NON_RENEW,
                new String[] {"100", "4", "100", "4"}, Map.of());
        assertContinuingDispositionRejected("NON_RENEW missing inputs", RenewalDisposition.NON_RENEW,
                new String[] {"100", "4", null, null}, Map.of());
        assertContinuingDispositionRejected("RENEW", RenewalDisposition.RENEW,
                new String[] {"100", "10", "108", "12"}, Map.of());
    }

    private void assertContinuingDispositionRejected(String label, RenewalDisposition disposition, String[] inputs,
                                                     Map<String, BigDecimal> replacedQuantityMap) {
        ArrBridgeLineInput line = withDisposition(disposition, true, inputs[0], inputs[1], inputs[2], inputs[3]);
        assertThatThrownBy(() -> service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.CONVERSION,
                "USD", List.of(), replacedQuantityMap, false, List.of(line))))
                .as(label)
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(ArrBridgeCalculatorService.INVALID_RENEWAL_DISPOSITION);
                    assertThat(ex.getMessage()).contains("L-DISP");
                });
    }

    @Test
    @DisplayName("Legacy conversion flows are unchanged when continuingRecurring is omitted or false: RENEW and REPLACE non-anchor lines stay zero, NON_RENEW stays churn")
    void omittedOrFalseFlagKeepsLegacyConversionDispositionBehaviour() {
        for (Boolean flag : new Boolean[] {null, Boolean.FALSE}) {
            ArrBridgeComponents renew = convert(withDisposition(RenewalDisposition.RENEW, flag, "100", "10", "108", "12"))
                    .rollup();
            assertThat(renew.endingArr()).as("RENEW " + flag).isEqualByComparingTo("0.00");
            assertThat(renew.churn()).as("RENEW " + flag).isEqualByComparingTo("0.00");

            ArrBridgeComponents replace = convert(withDisposition(RenewalDisposition.REPLACE, flag, "100", "10", "60", "25"))
                    .rollup();
            assertThat(replace.endingArr()).as("REPLACE " + flag).isEqualByComparingTo("0.00");

            ArrBridgeComponents nonRenew = convert(withDisposition(RenewalDisposition.NON_RENEW, flag, "100", "4", null, null))
                    .rollup();
            assertThat(nonRenew.churn()).as("NON_RENEW " + flag).isEqualByComparingTo("-400.00");
            assertThat(nonRenew.base()).as("NON_RENEW " + flag).isEqualByComparingTo("400.00");
            assertReconciles(nonRenew);
        }
    }

    @Test
    @DisplayName("Ordinary renewals are unchanged: REPLACE honours the pinned map (+200/+300), unmapped REPLACE is uncomputed, NON_RENEW churns, RENEW splits price and quantity")
    void ordinaryRenewalDispositionsAreUnchanged() {
        ArrBridgeLineInput replace = withDisposition(RenewalDisposition.REPLACE, null, "100", "10", "60", "25");
        ArrBridgeComponents mapped = service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.RENEWAL, "USD",
                List.of(), Map.of("L-DISP", new BigDecimal("20")), false, List.of(replace))).rollup();
        assertThat(mapped.base()).isEqualByComparingTo("1000.00");
        assertThat(mapped.priceEffect()).isEqualByComparingTo("200.00");
        assertThat(mapped.qtyEffect()).isEqualByComparingTo("300.00");
        assertThat(mapped.endingArr()).isEqualByComparingTo("1500.00");
        assertReconciles(mapped);

        ArrBridgeEvaluationResponse unmapped = service.evaluate(new ArrBridgeEvaluationRequest(
                ArrBridgeOperation.RENEWAL, "USD", List.of(), Map.of(), false, List.of(replace)));
        assertThat(unmapped.lineResults().get(0).uncomputedReason())
                .isEqualTo(ArrBridgeCalculatorService.REPLACE_QUANTITY_MAP_REQUIRED);
        assertThat(unmapped.rollup()).isNull();

        ArrBridgeComponents churn = service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.RENEWAL, "USD",
                List.of(), Map.of(), false,
                List.of(withDisposition(RenewalDisposition.NON_RENEW, null, "100", "4", null, null)))).rollup();
        assertThat(churn.churn()).isEqualByComparingTo("-400.00");

        ArrBridgeComponents renew = service.evaluate(new ArrBridgeEvaluationRequest(ArrBridgeOperation.RENEWAL, "USD",
                List.of(), Map.of(), false,
                List.of(withDisposition(RenewalDisposition.RENEW, null, "100", "10", "108", "12")))).rollup();
        assertThat(renew.priceEffect()).isEqualByComparingTo("80.00");
        assertThat(renew.qtyEffect()).isEqualByComparingTo("216.00");
        assertReconciles(renew);
    }

    @Test
    @DisplayName("A continuing conversion line with a null disposition is unaffected (1,000 -> 1,296: +80/+216)")
    void continuingWithNullDispositionStillComputes() {
        ArrBridgeComponents c = convert(withDisposition(null, true, "100", "10", "108", "12")).rollup();
        assertThat(c.priceEffect()).isEqualByComparingTo("80.00");
        assertThat(c.qtyEffect()).isEqualByComparingTo("216.00");
        assertThat(c.endingArr()).isEqualByComparingTo("1296.00");
    }

    private static void assertReconciles(ArrBridgeComponents c) {
        BigDecimal sum = c.base()
                .add(c.priceEffect())
                .add(c.qtyEffect())
                .add(c.crossSell())
                .add(c.conversion())
                .add(c.churn());
        assertThat(sum).isEqualByComparingTo(c.endingArr());
    }
}
