package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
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

        assertThat(waterfall.getSteps()).extracting(PricingWaterfallStep::getAmount)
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
