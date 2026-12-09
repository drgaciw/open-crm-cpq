package com.opencrm.pricing.arrbridge;

import com.opencrm.common.exception.BusinessException;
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

import java.math.BigDecimal;
import java.time.Clock;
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
