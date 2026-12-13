package com.opencrm.pricing.execution;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The pricing side of the shared 24-month sale. One named-seat line grows, one stays flat. */
class PricingFinancialWireTest {
    @Test
    void pricedPeriodsReconcileToTheQuoteInput() throws Exception {
        var seat = line("SEAT", 3, "19.99");
        seat.setPricedPeriods(List.of(period(1, 3), period(2, 4)));
        var result = PricingResult.builder().success(true).approvalState("APPROVED")
                .lineResults(List.of(seat, line("ADDON", 2, "12.34"))).build();
        // RampPricingStartup requires TERM_YEARS for ramp pricing.
        var metrics = new MetricsCalculator(AcvVersion.TERM_YEARS).calculate(result, 24);
        result.setFinancialMetrics(metrics);
        assertThat(metrics.getArr()).isEqualByComparingTo("1015.80");
        assertThat(metrics.getExitArr()).isEqualByComparingTo("1255.68");
        assertThat(metrics.getTcv()).isEqualByComparingTo("2271.48");
        assertThat(metrics.getAcv()).isEqualByComparingTo("1135.74");

        var mapper = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);
        var fixture = Path.of("../../contracts/scenarios/accepted-quote-financial.json");
        var actual = mapper.readTree(mapper.writeValueAsBytes(result));
        assertThat(actual).isEqualTo(mapper.readTree(fixture.toFile()).required("pricingResult"));
    }

    /** Captures the default scalar response used by the CAM known-gap probe. */
    @Test
    void flatQuoteMatchesPricingMetrics() throws Exception {
        var lines = List.of(line("SEAT", 3, "19.99"), line("ADDON", 2, "12.34"));
        lines.forEach(line -> line.setMetadata(Map.of("authoritativeProductType", "SAAS_SEAT_NAMED")));
        var result = PricingResult.builder().success(true).approvalState("APPROVED").lineResults(lines).build();
        result.setFinancialMetrics(new MetricsCalculator().calculate(result, 24));
        var mapper = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);
        var fixture = Path.of("../../contracts/scenarios/flat-quote-financial.json");
        var actual = mapper.readTree(mapper.writeValueAsBytes(result));
        assertThat(actual).isEqualTo(mapper.readTree(fixture.toFile()).required("pricingResult"));
    }

    private static PricingLineResult line(String product, int quantity, String price) {
        BigDecimal unit = new BigDecimal(price);
        return PricingLineResult.builder().productExternalId(product).lineItemType("SUBSCRIPTION")
                .quantity(quantity).listPrice(unit).unitPrice(unit).finalPrice(unit.multiply(BigDecimal.valueOf(quantity)))
                .metadata(Map.of("authoritativeProductType", "SAAS_SEAT_NAMED", "rampGovernanceEvaluated", true))
                .build();
    }

    private static PricedPeriod period(int sequence, int quantity) {
        BigDecimal unit = new BigDecimal("19.99");
        BigDecimal monthly = unit.multiply(BigDecimal.valueOf(quantity));
        return PricedPeriod.builder().sequence(sequence).startMonth(sequence == 1 ? 1 : 13)
                .months(12).quantity(quantity).netUnitPrice(unit).netMonthly(monthly)
                .periodAmount(monthly.multiply(BigDecimal.valueOf(12))).build();
    }
}
