package com.opencrm.pricing.amendment;

import com.opencrm.common.pricing.RampPriceBasis;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyRequest;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.PeriodEvaluationInput;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.ramp.RampPeriodPricer;
import com.opencrm.pricing.renewal.RenewalPriceAsOfPins;
import com.opencrm.pricing.renewal.RenewalUpliftMode;
import com.opencrm.pricing.renewal.RenewalUpliftRequest;
import com.opencrm.pricing.renewal.RenewalUpliftResolver;
import com.opencrm.pricing.renewal.RenewalUpliftRung;
import com.opencrm.pricing.renewal.RenewalUpliftRungKind;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Random;

import static java.math.BigDecimal.valueOf;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Independent fixed-point references. Inputs use ten-thousandths for unit prices and
 * basis points for rates. The bounded generators keep all intermediates within long.
 * Reproduce a failure with the seed and zero-based case number in its assertion.
 */
@Tag("unit")
class PricingFinancialPropertiesTest {
    private static final int CASES = 3_000;
    private static final long SEED = 0x5EED_2026L;

    /** Round ties away from zero without relying on BigDecimal's rounding implementation. */
    private static long nearest(long numerator, long denominator) {
        return Long.signum(numerator) * ((Math.abs(numerator) + denominator / 2) / denominator);
    }

    @Test
    void namedSeatRampsRoundUnitsThenMonthlyAmountsAtEachQuantityBreak() {
        var pricer = new RampPeriodPricer();
        var random = new Random(SEED);
        int[] quantities = {0, 1, 99, 100, 101, 499, 500, 501, 999, 1000, 1001};
        int[] retained = {100, 100, 100, 93, 93, 93, 88, 88, 88, 82, 82};
        LocalDate anchor = LocalDate.of(2024, 1, 31);
        for (int i = 0; i < CASES; i++) {
            int index = i % quantities.length;
            int qty = quantities[index];
            long list = random.nextInt(10_000_000) + 1L;
            int reduction = i % 17 == 0 ? 10_000 : random.nextInt(10_000);
            int months = 1 + random.nextInt(24);
            var first = RampStep.builder().sequence(1).startMonth(1).months(2).quantity(1)
                    .priceBasis(RampPriceBasis.ABSOLUTE).unitPrice(valueOf(list, 4)).build();
            var second = RampStep.builder().sequence(2).startMonth(3).months(months).quantity(qty)
                    .priceBasis(RampPriceBasis.DISCOUNT_FRACTION).discountFraction(valueOf(reduction, 4)).build();
            var line = PricingLineRequest.builder().lineItemType("SAAS_SEAT_NAMED")
                    .billingFrequency("MONTHLY").quantity(1).schedule(List.of(second, first)).build();
            var periods = pricer.price(line, valueOf(list, 4), 2 + months, 2, anchor);
            long unit = nearest(list * (10_000 - reduction) * retained[index], 1_000_000);
            long monthly = nearest(unit * qty, 100);
            String at = "seed=" + SEED + " case=" + i + " quantity=" + qty;
            assertEquals(valueOf(nearest(list, 100) * 2, 2), periods.getFirst().getPeriodAmount(), at);
            var period = periods.getLast();
            assertEquals(LocalDate.of(2024, 3, 31), period.getEffectiveDate(), at);
            assertEquals(valueOf(unit, 4), period.getNetUnitPrice(), at);
            assertEquals(valueOf(monthly, 2), period.getNetMonthly(), at);
            assertEquals(valueOf(monthly * months, 2), period.getPeriodAmount(), at);
            assertEquals(valueOf(nearest((list - unit) * 10_000, list), 4), period.getDiscountRate(), at);
        }
    }

    @Test
    void discountBasesAndMarginThresholdsAreIndependentOfRoundedMargin() {
        var evaluator = new CommercialDiscountAndFloorEvaluator();
        var band = new Guidance(valueOf(25, 2), valueOf(40, 2), valueOf(60, 2), "test");
        var random = new Random(SEED);
        int[] thresholds = {25, 40, 60};
        for (int i = 0; i < CASES; i++) {
            long net = 100L * (1 + random.nextInt(99_999));
            long list = net + random.nextInt(1_000_000);
            long eligible = i % 13 == 0 ? 0 : 1L + random.nextInt(10_000_000);
            int boundary = thresholds[i % 3];
            long cost = net / 100 * (100 - boundary) + (i / 3) % 3 - 1;
            var result = evaluator.evaluatePeriod(new PeriodEvaluationInput("period", valueOf(list, 2),
                    valueOf(eligible, 2), valueOf(net, 2), valueOf(cost, 2), band, null, null, 1));
            String at = "seed=" + SEED + " case=" + i + " margin boundary=" + boundary;
            var discounts = result.discountBreakdown();
            assertEquals(valueOf(nearest((list - net) * 10_000, list), 4), discounts.totalReductionFromListPct(), at);
            assertEquals(eligible > 0, discounts.discretionaryApplicable(), at);
            assertEquals(eligible == 0 ? null : valueOf(nearest((eligible - net) * 10_000, eligible), 4),
                    discounts.discretionaryDiscountPct(), at);
            long margin = (net - cost) * 100;
            assertEquals(margin < net * 25, result.guidanceFloorBreached(), at);
            assertEquals(margin < net * 40, result.guidanceTargetBreached(), at);
            assertEquals(margin > net * 60, result.guidanceCeilingBreached(), at);
            assertEquals(margin < net * 25 || margin > net * 60, result.anyBreach(), at);
        }
    }

    @Test
    void renewalIncreasesRespectExactCapAndExitNetBeforeExtension() {
        var resolver = new RenewalUpliftResolver();
        var random = new Random(SEED);
        var pins = new RenewalPriceAsOfPins(null, null, null, LocalDate.of(2025, 1, 1), "v1", null, null, null, null);
        for (int i = 0; i < CASES; i++) {
            long exit = random.nextInt(10_000_000);
            int bps = random.nextInt(10_001);
            int cap = random.nextInt(2_001);
            int qty = random.nextInt(10_001);
            int months = 1 + random.nextInt(60);
            var line = new RenewalUpliftRung(RenewalUpliftRungKind.LINE, "line", RenewalUpliftMode.UPLIFT_PCT,
                    null, valueOf(bps, 2), valueOf(cap, 2), null, true, null, null, null, null);
            var result = resolver.resolve(new RenewalUpliftRequest("USD", valueOf(exit, 4),
                    valueOf(qty, 2), months, pins, List.of(line)));
            long proposed = nearest(exit * (10_000 + bps), 10_000);
            long maximum = exit + exit * cap / 10_000;
            long unit = Math.clamp(proposed, exit, maximum);
            String at = "seed=" + SEED + " case=" + i + " uplift=" + bps + " cap=" + cap;
            assertEquals(valueOf(unit, 4), result.unitPrice(), at);
            assertEquals(valueOf(nearest(unit * qty, 10_000) * months, 2), result.extendedAmount(), at);
        }
    }

    @Test
    void inclusiveDayProrationRoundsOnceAtCurrencyPrecisionIncludingLeapDays() {
        var service = AmendmentPricePolicyService.withoutPriceBookClient();
        var random = new Random(SEED);
        String[] currencies = {"JPY", "USD", "KWD"};
        int[] scales = {0, 2, 3};
        int[] divisors = {10_000, 100, 10};
        for (int i = 0; i < CASES; i++) {
            int c = i % 3;
            LocalDate start = LocalDate.of(2023 + i / 36 % 4, 1 + (i / 3) % 12, 1);
            int days = start.lengthOfMonth();
            int used = switch (i % 7) {
                case 0 -> days;
                case 1 -> 1;
                default -> 1 + random.nextInt(days);
            };
            long rate = random.nextInt(10_000_000);
            int qty = 1 + random.nextInt(500);
            int following = random.nextInt(36);
            var request = new AmendmentPricePolicyRequest(currencies[c], null, null, valueOf(qty), valueOf(rate, 4),
                    start.plusDays(days - used), "SKU", null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, start, start.plusDays(days - 1), following, null, null, null);
            var result = service.evaluate(request);
            long current = nearest(rate * qty * used, (long) days * divisors[c]);
            long later = nearest(rate * qty * following, divisors[c]);
            String at = "seed=" + SEED + " case=" + i + " currency=" + currencies[c] + " days=" + used;
            assertEquals(valueOf(nearest(used * 1_000_000L, days), 6), result.prorationFactor(), at);
            assertEquals(valueOf(used == days ? 0 : current, scales[c]), result.openingStubAmount(), at);
            assertEquals(valueOf(later, scales[c]), result.followingPeriodsAmount(), at);
            assertEquals(valueOf(current + later, scales[c]), result.netAmount(), at);
        }
    }
}
