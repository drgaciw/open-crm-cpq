package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WaterfallExplainServiceTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private PricingAuditLogRepository repository;
    private WaterfallExplainService service;
    private MockMvc mvc;
    private static final String TRACE = "{\"steps\":[{\"stepType\":\"DISCOUNT\",\"amount\":-1.25},{\"stepType\":\"NET_PRICE\",\"amount\":8.75}]}";

    @BeforeEach
    void setup() {
        repository = mock(PricingAuditLogRepository.class);
        service = new WaterfallExplainService(repository, mapper);
        PricingExecutionController controller = new PricingExecutionController(mock(PricingExecutionService.class), new PriceOverridePolicy(new com.opencrm.security.CurrentActor("service:test", true)), new PricingAuditViews());
        controller.setWaterfallExplainService(service);
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private PricingAuditLog row(long id) {
        return PricingAuditLog.builder().id(id).quoteExternalId("Q-1")
                .executedAt(Instant.parse("2026-01-01T00:00:00Z")).waterfallTrace(TRACE).build();
    }

    @Test
    void preservesRecordedOrderAndUsesIdToBreakTimestampTie() {
        PricingAuditLog latest = row(2);
        latest.setWaterfallTrace("{\"steps\":[{\"stepType\":\"NET_PRICE\",\"amount\":9.00}]}");
        when(repository.findByQuoteExternalIdOrderByExecutedAtDesc("Q-1")).thenReturn(List.of(latest, row(1)));
        assertThat(service.explain("Q-1", null).getSteps().getFirst().getAmount()).isEqualByComparingTo("9.00");
    }

    @Test
    void historicalSnapshotFallbackDoesNotRecalculate() throws Exception {
        PricingAuditLog historical = row(1);
        historical.setWaterfallTrace(null);
        historical.setOutputSnapshot("{\"waterfall\":" + TRACE + "}");
        when(repository.findById(1L)).thenReturn(Optional.of(historical));
        assertThat(service.explain("Q-1", 1L).getSteps()).extracting(step -> step.getStepType().name())
                .containsExactly("DISCOUNT", "NET_PRICE");
        verify(repository).findById(1L);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void overflowCostBasisRowExplainsFromWrappedTraceWithoutCostAndKeepsScale() {
        PricingAuditLog overflow = row(1);
        overflow.setTraceStatus(com.opencrm.pricing.execution.trace.TraceStatus.OVERFLOW);
        overflow.setWaterfallTrace("{\"margin\":{\"unitCost\":4.10,\"marginFraction\":0.5},\"waterfall\":"
                + "{\"steps\":[{\"stepType\":\"DISCOUNT\",\"amount\":-1.20,\"marginPercent\":12.5},"
                + "{\"stepType\":\"NET_PRICE\",\"amount\":8.80}]}}");
        when(repository.findById(1L)).thenReturn(Optional.of(overflow));
        var waterfall = service.explain("Q-1", 1L);
        assertThat(waterfall.getSteps()).extracting(step -> step.getStepType().name())
                .containsExactly("DISCOUNT", "NET_PRICE");
        assertThat(waterfall.getSteps().getFirst().getAmount()).isEqualTo(new java.math.BigDecimal("-1.20"));
        assertThat(waterfall.getSteps().get(1).getAmount()).isEqualTo(new java.math.BigDecimal("8.80"));
    }

    @Test
    void undecodableTraceOnOverflowRowIsInvalid() {
        PricingAuditLog overflow = row(1);
        overflow.setTraceStatus(com.opencrm.pricing.execution.trace.TraceStatus.OVERFLOW);
        overflow.setWaterfallTrace("not json at all");
        when(repository.findById(1L)).thenReturn(Optional.of(overflow));
        assertThatThrownBy(() -> service.explain("Q-1", 1L)).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("AUDIT_WATERFALL_INVALID"));
    }

    @Test
    void wrappedTraceWithMarginButNoWaterfallIsInvalid() {
        PricingAuditLog overflow = row(1);
        overflow.setTraceStatus(com.opencrm.pricing.execution.trace.TraceStatus.OVERFLOW);
        overflow.setWaterfallTrace("{\"margin\":{\"unitCost\":4.10}}");
        when(repository.findById(1L)).thenReturn(Optional.of(overflow));
        assertThatThrownBy(() -> service.explain("Q-1", 1L)).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("AUDIT_WATERFALL_INVALID"));
    }

    @Test
    void doesNotExposeAnAuditBelongingToAnotherQuote() {
        when(repository.findById(1L)).thenReturn(Optional.of(row(1)));
        assertThatThrownBy(() -> service.explain("OTHER", 1L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void rejectsCorruptAndMissingWaterfall() {
        PricingAuditLog audit = row(1);
        when(repository.findById(1L)).thenReturn(Optional.of(audit));
        for (String trace : List.of("bad json", "null", "{}")) {
            audit.setWaterfallTrace(trace);
            assertThatThrownBy(() -> service.explain("Q-1", 1L)).isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("AUDIT_WATERFALL_INVALID"));
        }
    }

    @Test
    void endpointReturnsRecordedStepsInOrder() throws Exception {
        when(repository.findById(1L)).thenReturn(Optional.of(row(1)));
        mvc.perform(get("/api/v1/pricing/waterfall/Q-1").param("auditId", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.steps[0].stepType").value("DISCOUNT"))
                .andExpect(jsonPath("$.data.steps[1].amount").value(8.75));
    }

    private static final String LINE_TRACE = "{\"steps\":["
            + "{\"stepType\":\"PERIOD_SELECTION\",\"amount\":10.00,\"lineIndex\":0,\"productExternalId\":\"P-A\"},"
            + "{\"stepType\":\"PERIOD_SELECTION\",\"amount\":20.00,\"lineIndex\":1,\"productExternalId\":\"P-B\"},"
            + "{\"stepType\":\"DISCOUNT\",\"amount\":-2.00,\"lineIndex\":1,\"productExternalId\":\"P-B\"},"
            + "{\"stepType\":\"NET_PRICE\",\"amount\":28.00}]}";

    @Test
    void explainLineReturnsOnlyThatLinesStepsInRecordedOrder() {
        PricingAuditLog audit = row(1);
        audit.setWaterfallTrace(LINE_TRACE);
        when(repository.findById(1L)).thenReturn(Optional.of(audit));
        assertThat(service.explainLine("Q-1", 1L, 1).getSteps()).extracting(step -> step.getStepType().name())
                .containsExactly("PERIOD_SELECTION", "DISCOUNT");
        assertThat(service.explainLine("Q-1", 1L, 1).getSteps()).allSatisfy(step -> {
            assertThat(step.getLineIndex()).isEqualTo(1);
            assertThat(step.getProductExternalId()).isEqualTo("P-B");
        });
        assertThat(service.explainLine("Q-1", 1L, 0).getSteps()).hasSize(1);
    }

    @Test
    void explainLineForUnknownLineIs404AndOldSnapshotsStillExplain() {
        PricingAuditLog audit = row(1); // TRACE predates line attribution: no lineIndex/productExternalId.
        when(repository.findById(1L)).thenReturn(Optional.of(audit));
        assertThat(service.explain("Q-1", 1L).getSteps()).hasSize(2)
                .allSatisfy(step -> assertThat(step.getLineIndex()).isNull());
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, 0)).isInstanceOf(ResourceNotFoundException.class);
        audit.setWaterfallTrace(LINE_TRACE);
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, 7)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, -1)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void oldOutputSnapshotWithoutLineFieldsStillExplains() {
        PricingAuditLog historical = row(1);
        historical.setWaterfallTrace(null);
        historical.setOutputSnapshot("{\"waterfall\":" + TRACE + "}");
        when(repository.findById(1L)).thenReturn(Optional.of(historical));
        assertThat(service.explain("Q-1", 1L).getSteps()).hasSize(2);
    }

    @Test
    void lineEndpointReturnsLineStepsAndOmitsNullAttribution() throws Exception {
        PricingAuditLog audit = row(1);
        audit.setWaterfallTrace(LINE_TRACE);
        when(repository.findById(1L)).thenReturn(Optional.of(audit));
        mvc.perform(get("/api/v1/pricing/waterfall/Q-1/lines/0").param("auditId", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.steps.length()").value(1))
                .andExpect(jsonPath("$.data.steps[0].lineIndex").value(0))
                .andExpect(jsonPath("$.data.steps[0].productExternalId").value("P-A"));
        mvc.perform(get("/api/v1/pricing/waterfall/Q-1/lines/9").param("auditId", "1")).andExpect(status().isNotFound());
        // Quote-level steps carry no attribution keys at all.
        mvc.perform(get("/api/v1/pricing/waterfall/Q-1").param("auditId", "1"))
                .andExpect(jsonPath("$.data.steps[3].lineIndex").doesNotExist())
                .andExpect(jsonPath("$.data.steps[3].productExternalId").doesNotExist());
    }

    @Test
    void endpointReturnsLatestAndMissingIs404() throws Exception {
        when(repository.findByQuoteExternalIdOrderByExecutedAtDesc("Q-1")).thenReturn(List.of(row(1)));
        mvc.perform(get("/api/v1/pricing/waterfall/Q-1")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/pricing/waterfall/missing")).andExpect(status().isNotFound());
    }

    @Test
    void explainLineOnFlatOnlyOverflowCostRowDerivesAttributedStepsWithoutCostAndPreservesScale() throws Exception {
        PricingAuditLog overflow = row(1);
        overflow.setTraceStatus(com.opencrm.pricing.execution.trace.TraceStatus.OVERFLOW);
        overflow.setWaterfallTrace("{\"margin\":{\"unitCost\":4.10,\"marginFraction\":0.5},\"waterfall\":"
                + "{\"steps\":[{\"stepType\":\"LIST_PRICE\",\"amount\":100.00,\"runningTotal\":100.00},"
                + "{\"stepType\":\"NET_PRICE\",\"amount\":87.50,\"runningTotal\":87.50}]}}");
        overflow.setOutputSnapshot("{\"success\":true,\"lineResults\":[{"
                + "\"productExternalId\":\"PROD-FLAT\",\"quantity\":2,\"listPrice\":50.00,"
                + "\"discountAmount\":12.50,\"surchargeAmount\":0.00,\"finalPrice\":87.50,"
                + "\"metadata\":{\"margin\":{\"unitCost\":4.10,\"marginFraction\":0.5}}}],"
                + "\"waterfall\":{\"steps\":[{\"stepType\":\"LIST_PRICE\",\"amount\":100.00,\"runningTotal\":100.00},"
                + "{\"stepType\":\"NET_PRICE\",\"amount\":87.50,\"runningTotal\":87.50}]}}");
        when(repository.findById(1L)).thenReturn(Optional.of(overflow));

        var result = service.explainLine("Q-1", 1L, 0);
        assertThat(result.getSteps()).extracting(step -> step.getStepType().name())
                .containsExactly("LIST_PRICE", "DISCOUNT", "NET_PRICE");
        assertThat(result.getSteps()).allSatisfy(step -> {
            assertThat(step.getLineIndex()).isEqualTo(0);
            assertThat(step.getProductExternalId()).isEqualTo("PROD-FLAT");
        });
        assertThat(result.getSteps().get(0).getAmount()).isEqualTo(new java.math.BigDecimal("100.00"));
        assertThat(result.getSteps().get(1).getAmount()).isEqualTo(new java.math.BigDecimal("-12.50"));
        assertThat(result.getSteps().get(2).getRunningTotal()).isEqualTo(new java.math.BigDecimal("87.50"));

        String body = mvc.perform(get("/api/v1/pricing/waterfall/Q-1/lines/0").param("auditId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.steps.length()").value(3))
                .andExpect(jsonPath("$.data.steps[0].lineIndex").value(0))
                .andExpect(jsonPath("$.data.steps[0].productExternalId").value("PROD-FLAT"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("unitCost", "marginFraction", "marginPercent");

        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, -1)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, 1)).isInstanceOf(ResourceNotFoundException.class);
        verify(repository, atLeastOnce()).findById(1L);
    }

    @Test
    void explainLineOnMixedQuoteTrailingFlatLineDerivesStepsInsteadOf404() {
        PricingAuditLog mixed = row(1);
        mixed.setWaterfallTrace("{\"steps\":["
                + "{\"stepType\":\"PERIOD_SELECTION\",\"amount\":120.00,\"runningTotal\":120.00,\"lineIndex\":0,\"productExternalId\":\"P-RAMP\"},"
                + "{\"stepType\":\"NET_PRICE\",\"amount\":170.00,\"runningTotal\":170.00}]}");
        mixed.setOutputSnapshot("{\"success\":true,\"lineResults\":["
                + "{\"productExternalId\":\"P-RAMP\",\"quantity\":1,\"listPrice\":10.00,\"finalPrice\":120.00,"
                + "\"pricedPeriods\":[{\"sequence\":1,\"startMonth\":1,\"months\":12,\"quantity\":1,\"netUnitPrice\":10.00,\"netMonthly\":10.00,\"periodAmount\":120.00}]},"
                + "{\"productExternalId\":\"P-FLAT-TRAIL\",\"quantity\":5,\"listPrice\":12.00,\"discountAmount\":10.00,\"finalPrice\":50.00}]}");
        when(repository.findById(1L)).thenReturn(Optional.of(mixed));

        // Ramp line 0 keeps its recorded quote-waterfall slice unchanged
        var rampLine = service.explainLine("Q-1", 1L, 0);
        assertThat(rampLine.getSteps()).extracting(step -> step.getStepType().name())
                .containsExactly("PERIOD_SELECTION");
        assertThat(rampLine.getSteps().getFirst().getProductExternalId()).isEqualTo("P-RAMP");

        // Trailing flat line 1 derives attributed steps instead of 404
        var trailingFlat = service.explainLine("Q-1", 1L, 1);
        assertThat(trailingFlat.getSteps()).extracting(step -> step.getStepType().name())
                .containsExactly("LIST_PRICE", "DISCOUNT", "NET_PRICE");
        assertThat(trailingFlat.getSteps()).allSatisfy(step -> {
            assertThat(step.getLineIndex()).isEqualTo(1);
            assertThat(step.getProductExternalId()).isEqualTo("P-FLAT-TRAIL");
        });
        assertThat(trailingFlat.getSteps().get(0).getAmount()).isEqualTo(new java.math.BigDecimal("60.00"));
        assertThat(trailingFlat.getSteps().get(2).getRunningTotal()).isEqualTo(new java.math.BigDecimal("50.00"));

        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, 2)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, -1)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void explainLineOnMixedQuoteInteriorFlatLineDerivesStepsInsteadOfEmpty() {
        PricingAuditLog mixed = row(1);
        mixed.setWaterfallTrace("{\"steps\":["
                + "{\"stepType\":\"PERIOD_SELECTION\",\"amount\":100.00,\"runningTotal\":100.00,\"lineIndex\":0,\"productExternalId\":\"P-RAMP-0\"},"
                + "{\"stepType\":\"PERIOD_SELECTION\",\"amount\":200.00,\"runningTotal\":300.00,\"lineIndex\":2,\"productExternalId\":\"P-RAMP-2\"},"
                + "{\"stepType\":\"NET_PRICE\",\"amount\":345.00,\"runningTotal\":345.00}]}");
        mixed.setOutputSnapshot("{\"success\":true,\"lineResults\":["
                + "{\"productExternalId\":\"P-RAMP-0\",\"quantity\":1,\"listPrice\":10.00,\"finalPrice\":100.00,"
                + "\"pricedPeriods\":[{\"sequence\":1,\"startMonth\":1,\"months\":10,\"quantity\":1,\"netUnitPrice\":10.00,\"netMonthly\":10.00,\"periodAmount\":100.00}]},"
                + "{\"productExternalId\":\"P-FLAT-MID\",\"quantity\":3,\"listPrice\":15.00,\"finalPrice\":45.00},"
                + "{\"productExternalId\":\"P-RAMP-2\",\"quantity\":2,\"listPrice\":10.00,\"finalPrice\":200.00,"
                + "\"pricedPeriods\":[{\"sequence\":1,\"startMonth\":1,\"months\":10,\"quantity\":2,\"netUnitPrice\":10.00,\"netMonthly\":20.00,\"periodAmount\":200.00}]}]}");
        when(repository.findById(1L)).thenReturn(Optional.of(mixed));

        var interiorFlat = service.explainLine("Q-1", 1L, 1);
        assertThat(interiorFlat.getSteps()).extracting(step -> step.getStepType().name())
                .containsExactly("LIST_PRICE", "NET_PRICE");
        assertThat(interiorFlat.getSteps()).allSatisfy(step -> {
            assertThat(step.getLineIndex()).isEqualTo(1);
            assertThat(step.getProductExternalId()).isEqualTo("P-FLAT-MID");
        });
        assertThat(interiorFlat.getSteps().getLast().getRunningTotal()).isEqualTo(new java.math.BigDecimal("45.00"));
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, 3)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void explainLineGuardsPartialHistoricalLineWithoutListOrFinalPrice() {
        PricingAuditLog partial = row(1);
        partial.setOutputSnapshot("{\"success\":true,\"lineResults\":[{\"productExternalId\":\"P-PARTIAL\",\"quantity\":1}]}");
        when(repository.findById(1L)).thenReturn(Optional.of(partial));

        assertThat(service.explainLine("Q-1", 1L, 0).getSteps()).isEmpty();
        assertThatThrownBy(() -> service.explainLine("Q-1", 1L, 1)).isInstanceOf(ResourceNotFoundException.class);
    }
}
