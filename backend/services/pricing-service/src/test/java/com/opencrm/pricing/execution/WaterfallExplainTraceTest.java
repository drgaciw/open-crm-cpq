package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.pricing.waterfall.PricingWaterfall;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DRG-311 AC3: explain reads the compressed trace of new rows, and old rows keep working unchanged. */
@Tag("unit")
@DisplayName("DRG-311 explain over compressed and legacy traces")
class WaterfallExplainTraceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final PricingAuditLogRepository repository = mock(PricingAuditLogRepository.class);
    private final WaterfallExplainService service = new WaterfallExplainService(repository, MAPPER);

    @Test
    @DisplayName("a row with only the compressed trace is explained from it")
    void explainsFromCompressedTrace() throws Exception {
        PricingAuditLog row = row(1L);
        row.setCalculationTrace(new CalculationTraceCodec(MAPPER).encode(trace("7.25")).bytes());
        row.setTraceStatus(TraceStatus.CAPTURED);
        when(repository.findById(1L)).thenReturn(Optional.of(row));

        PricingWaterfall waterfall = service.explain("Q-1", 1L);

        assertThat(waterfall.getSteps()).extracting(step -> step.getAmount())
                .containsExactly(new BigDecimal("7.25"));
        assertThat(service.explainLine("Q-1", 1L, 0).getSteps()).hasSize(1);
    }

    @Test
    @DisplayName("the compressed trace wins over the legacy text columns of the same row")
    void compressedTraceIsPreferred() throws Exception {
        PricingAuditLog row = row(1L);
        row.setWaterfallTrace("{\"steps\":[{\"stepType\":\"NET_PRICE\",\"amount\":1.00}]}");
        row.setCalculationTrace(new CalculationTraceCodec(MAPPER).encode(trace("7.25")).bytes());
        row.setTraceStatus(TraceStatus.CAPTURED);
        when(repository.findById(1L)).thenReturn(Optional.of(row));

        assertThat(service.explain("Q-1", 1L).getSteps().getFirst().getAmount()).isEqualTo(new BigDecimal("7.25"));
    }

    @Test
    @DisplayName("an overflowed trace falls back to the legacy waterfall_trace text")
    void overflowFallsBackToLegacyText() throws Exception {
        PricingAuditLog row = row(1L);
        row.setWaterfallTrace("{\"steps\":[{\"stepType\":\"NET_PRICE\",\"amount\":3.00}]}");
        CalculationTrace header = new CalculationTrace(CalculationTrace.CURRENT_VERSION, null, "pricebook:none",
                "ruleset:none", Instant.EPOCH, "Z", null, null, null, null);
        row.setCalculationTrace(new CalculationTraceCodec(MAPPER).encode(header).bytes());
        row.setTraceStatus(TraceStatus.OVERFLOW);
        when(repository.findById(1L)).thenReturn(Optional.of(row));

        assertThat(service.explain("Q-1", 1L).getSteps().getFirst().getAmount()).isEqualByComparingTo("3.00");
    }

    @Test
    @DisplayName("an old uncompressed row with no trace columns is explained as before")
    void legacyRowUnchanged() {
        PricingAuditLog row = row(1L);
        row.setWaterfallTrace("{\"steps\":[{\"stepType\":\"NET_PRICE\",\"amount\":4.00}]}");
        when(repository.findById(1L)).thenReturn(Optional.of(row));

        assertThat(service.explain("Q-1", 1L).getSteps().getFirst().getAmount()).isEqualByComparingTo("4.00");
    }

    @Test
    @DisplayName("corrupt trace bytes fall back to the legacy text columns of the row")
    void corruptTraceFallsBack() {
        PricingAuditLog row = row(1L);
        row.setWaterfallTrace("{\"steps\":[{\"stepType\":\"NET_PRICE\",\"amount\":5.00}]}");
        row.setCalculationTrace(new byte[]{0x1f, (byte) 0x8b, 1, 2, 3});
        row.setTraceStatus(TraceStatus.CAPTURED);
        when(repository.findById(1L)).thenReturn(Optional.of(row));

        assertThat(service.explain("Q-1", 1L).getSteps().getFirst().getAmount()).isEqualByComparingTo("5.00");
    }

    @Test
    @DisplayName("corrupt trace bytes with no legacy waterfall are reported as an invalid recorded waterfall")
    void corruptTraceIsInvalid() {
        PricingAuditLog row = row(1L);
        row.setCalculationTrace(new byte[]{0x1f, (byte) 0x8b, 1, 2, 3});
        row.setTraceStatus(TraceStatus.CAPTURED);
        when(repository.findById(1L)).thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.explain("Q-1", 1L)).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo("AUDIT_WATERFALL_INVALID"));
    }

    @Test
    @DisplayName("CAPTURED compressed trace derives attributed flat-line steps with exact scale and 404s out-of-range")
    void capturedTraceDerivesFlatOnlyAndTrailingFlatLineSteps() throws Exception {
        PricingWaterfall quoteWaterfall = PricingWaterfall.builder().steps(List.of(
                PricingWaterfallStep.builder().stepType(WaterfallStepType.PERIOD_SELECTION)
                        .description("Period 1").amount(new BigDecimal("120.00")).runningTotal(new BigDecimal("120.00"))
                        .lineIndex(0).productExternalId("P-RAMP").build(),
                PricingWaterfallStep.builder().stepType(WaterfallStepType.LIST_PRICE)
                        .description("Sum of line list prices").amount(new BigDecimal("60.00"))
                        .runningTotal(new BigDecimal("60.00")).build(),
                PricingWaterfallStep.builder().stepType(WaterfallStepType.NET_PRICE)
                        .description("Sum of line final prices").amount(new BigDecimal("162.50"))
                        .runningTotal(new BigDecimal("162.50")).build()
        )).build();
        PricingLineResult rampLine = PricingLineResult.builder()
                .productExternalId("P-RAMP").quantity(1).listPrice(new BigDecimal("10.00"))
                .finalPrice(new BigDecimal("120.00"))
                .pricedPeriods(List.of(PricedPeriod.builder().sequence(1).startMonth(1).months(12)
                        .quantity(1).netUnitPrice(new BigDecimal("10.00")).netMonthly(new BigDecimal("10.00"))
                        .periodAmount(new BigDecimal("120.00")).build()))
                .build();
        PricingLineResult flatLine = PricingLineResult.builder()
                .productExternalId("P-FLAT").quantity(2).listPrice(new BigDecimal("25.00"))
                .discountAmount(new BigDecimal("7.50")).surchargeAmount(BigDecimal.ZERO)
                .finalPrice(new BigDecimal("42.50"))
                .metadata(java.util.Map.of("margin", java.util.Map.of("unitCost", "9.99")))
                .build();
        CalculationTrace captured = new CalculationTrace(
                CalculationTrace.CURRENT_VERSION, null, "pricebook:1", "ruleset:1",
                Instant.EPOCH, "Z", null, null, null,
                PricingResult.builder().success(true).lineResults(List.of(rampLine, flatLine))
                        .waterfall(quoteWaterfall).build());

        PricingAuditLog row = row(1L);
        row.setOutputSnapshot(null); // proves derivation reads from CAPTURED CalculationTrace, not outputSnapshot
        row.setCalculationTrace(new CalculationTraceCodec(MAPPER).encode(captured).bytes());
        row.setTraceStatus(TraceStatus.CAPTURED);
        when(repository.findById(1L)).thenReturn(Optional.of(row));

        assertThat(service.explainLine("Q-1", 1L, 0).getSteps())
                .extracting(step -> step.getStepType())
                .containsExactly(WaterfallStepType.PERIOD_SELECTION);

        List<PricingWaterfallStep> derived = service.explainLine("Q-1", 1L, 1).getSteps();
        assertThat(derived).extracting(pricingWaterfallStep -> pricingWaterfallStep.getStepType())
                .containsExactly(WaterfallStepType.LIST_PRICE, WaterfallStepType.DISCOUNT, WaterfallStepType.NET_PRICE);
        assertThat(derived).allSatisfy(step -> {
            assertThat(step.getLineIndex()).isEqualTo(1);
            assertThat(step.getProductExternalId()).isEqualTo("P-FLAT");
        });
        assertThat(derived.get(0).getAmount()).isEqualTo(new BigDecimal("50.00"));
        assertThat(derived.get(1).getAmount()).isEqualTo(new BigDecimal("-7.50"));
        assertThat(derived.get(2).getRunningTotal()).isEqualTo(new BigDecimal("42.50"));
        assertThat(MAPPER.writeValueAsString(derived)).doesNotContain("unitCost", "margin");

        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, -1)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, 2)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("CAPTURED flat-only quote with no line-attributed quote steps derives line 0 from CalculationTrace")
    void capturedFlatOnlyQuoteDerivesLineZero() throws Exception {
        PricingWaterfall quoteWaterfall = PricingWaterfall.builder().steps(List.of(
                PricingWaterfallStep.builder().stepType(WaterfallStepType.LIST_PRICE)
                        .description("Sum of line list prices").amount(new BigDecimal("30.00"))
                        .runningTotal(new BigDecimal("30.00")).build(),
                PricingWaterfallStep.builder().stepType(WaterfallStepType.NET_PRICE)
                        .description("Sum of line final prices").amount(new BigDecimal("30.00"))
                        .runningTotal(new BigDecimal("30.00")).build()
        )).build();
        PricingLineResult flatLine = PricingLineResult.builder()
                .productExternalId("P-SOLO").quantity(3).listPrice(new BigDecimal("10.00"))
                .discountAmount(new BigDecimal("0.00")).surchargeAmount(BigDecimal.ZERO)
                .finalPrice(new BigDecimal("30.00")).build();
        CalculationTrace captured = new CalculationTrace(
                CalculationTrace.CURRENT_VERSION, null, "pricebook:1", "ruleset:1",
                Instant.EPOCH, "Z", null, null, null,
                PricingResult.builder().success(true).lineResults(List.of(flatLine))
                        .waterfall(quoteWaterfall).build());

        PricingAuditLog row = row(2L);
        row.setOutputSnapshot(null);
        row.setCalculationTrace(new CalculationTraceCodec(MAPPER).encode(captured).bytes());
        row.setTraceStatus(TraceStatus.CAPTURED);
        when(repository.findById(2L)).thenReturn(Optional.of(row));

        List<PricingWaterfallStep> derived = service.explainLine("Q-1", 2L, 0).getSteps();
        assertThat(derived).extracting(pricingWaterfallStep -> pricingWaterfallStep.getStepType())
                .containsExactly(WaterfallStepType.LIST_PRICE, WaterfallStepType.NET_PRICE);
        assertThat(derived.get(0).getAmount()).isEqualTo(new BigDecimal("30.00"));
        assertThat(derived.get(1).getRunningTotal()).isEqualTo(new BigDecimal("30.00"));
        assertThat(derived).allSatisfy(step -> {
            assertThat(step.getLineIndex()).isEqualTo(0);
            assertThat(step.getProductExternalId()).isEqualTo("P-SOLO");
        });
        assertThatThrownBy(() -> service.explainLine("Q-1", 2L, 1)).isInstanceOf(ResourceNotFoundException.class);
    }

    private static PricingAuditLog row(long id) {
        return PricingAuditLog.builder().id(id).quoteExternalId("Q-1").inputSnapshot("{}").outputSnapshot("{}")
                .executedAt(Instant.parse("2026-01-01T00:00:00Z")).build();
    }

    private static CalculationTrace trace(String amount) {
        PricingWaterfall waterfall = PricingWaterfall.builder().steps(List.of(PricingWaterfallStep.builder()
                .stepType(WaterfallStepType.NET_PRICE).amount(new BigDecimal(amount))
                .runningTotal(new BigDecimal(amount)).lineIndex(0).productExternalId("P-1").build())).build();
        return new CalculationTrace(CalculationTrace.CURRENT_VERSION, null, "pricebook:none", "ruleset:none",
                Instant.EPOCH, "Z", null, null, null, PricingResult.builder().success(true).waterfall(waterfall).build());
    }
}
