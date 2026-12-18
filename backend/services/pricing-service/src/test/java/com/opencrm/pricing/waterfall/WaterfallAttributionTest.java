package com.opencrm.pricing.waterfall;

import com.opencrm.pricing.lines.LineWaterfall;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
@DisplayName("Named-seat waterfall attribution")
class WaterfallAttributionTest {

    @Test
    @DisplayName("500 x $100 names the $88 unit and $44,000 extended step from the compiler contract")
    void namedSeatVolumeStepUsesCompilerContract() {
        PricingLineResult line = PricingLineResult.builder()
                .productExternalId("SEAT")
                .lineItemType("SAAS_SEAT_NAMED")
                .quantity(500)
                .listPrice(new BigDecimal("100"))
                .unitPrice(new BigDecimal("88"))
                .discountAmount(new BigDecimal("6000"))
                .finalPrice(new BigDecimal("44000"))
                .explanationCodes(List.of("DISC_VOLUME_NAMED_SEAT"))
                .metadata(Map.of(
                        "revision", "spoofed-rev",
                        "reason", "spoofed-reason",
                        "policyVersion", 4,
                        "policyRule", "DISC_VOLUME_NAMED_SEAT"))
                .build();

        List<PricingWaterfallStep> steps = LineWaterfall.steps(0, line, List.of());

        assertThat(steps).extracting(PricingWaterfallStep::getStepType)
                .containsExactly(WaterfallStepType.LIST_PRICE, WaterfallStepType.DISCOUNT, WaterfallStepType.NET_PRICE);
        assertThat(steps.get(0).getRunningTotal()).isEqualByComparingTo("50000");
        PricingWaterfallStep net = steps.get(2);
        assertThat(net.getRunningTotal()).isEqualByComparingTo("44000");
        assertThat(net.getAmount()).isEqualByComparingTo("44000");
        assertThat(steps).allSatisfy(step -> {
            assertThat(step.getRevision()).isEqualTo("4");
            assertThat(step.getReason()).isEqualTo("DISC_VOLUME_NAMED_SEAT");
        });
    }

    @Test
    @DisplayName("a line with no compiler fields stays unattributed")
    void legacyLineHasNoRevisionOrReason() {
        PricingLineResult line = PricingLineResult.builder()
                .productExternalId("SEAT")
                .quantity(500)
                .listPrice(new BigDecimal("100"))
                .unitPrice(new BigDecimal("100"))
                .finalPrice(new BigDecimal("50000"))
                .metadata(Map.of("revision", "spoofed-rev", "reason", "spoofed-reason"))
                .build();

        assertThat(WaterfallAttribution.revision(line)).isNull();
        assertThat(WaterfallAttribution.reason(line)).isNull();
        assertThat(LineWaterfall.steps(0, line, List.of()))
                .allSatisfy(step -> {
                    assertThat(step.getRevision()).isNull();
                    assertThat(step.getReason()).isNull();
                });
    }

    @Test
    @DisplayName("a skip reason is shown when the compiler wrote no explanation code")
    void skipReasonIsTheReason() {
        PricingLineResult line = PricingLineResult.builder()
                .metadata(Map.of("policyVersion", "9", "policySkipReason", "BELOW_MINIMUM_MONTHS"))
                .build();

        assertThat(WaterfallAttribution.revision(line)).isEqualTo("9");
        assertThat(WaterfallAttribution.reason(line)).isEqualTo("BELOW_MINIMUM_MONTHS");
    }
}
