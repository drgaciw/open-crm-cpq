package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.CalculationReplayService.ComparisonTermsOverride;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayOutcome;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.waterfall.PricingResult;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

import static com.opencrm.pricing.execution.CalculationReplayService.ReplayMode.CURRENT_CATALOG_COMPARISON;
import static com.opencrm.pricing.execution.CalculationReplayService.ReplayMode.PINNED_VERSION_REEVALUATION;
import static com.opencrm.pricing.execution.CalculationReplayService.ReplayMode.STORED_EVIDENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.ignoreStubs;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
class WaterfallReplayVersionValidationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
    private final PricingExecutionService pricing = mock(PricingExecutionService.class);
    private final CalculationReplayService service = new CalculationReplayService(audits, pricing, MAPPER);
    private final PricingResult result = PricingResult.builder().success(true).build();
    private final ObjectNode trace = MAPPER.createObjectNode()
            .put("pricedAt", "2026-01-15T12:00:00Z")
            .put("traceVersion", 1)
            .set("context", MAPPER.createObjectNode().put("currency", "USD"));

    @AfterEach
    void onlyReadsAudits() {
        verifyNoMoreInteractions(ignoreStubs(audits));
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "null", "true", "\"1\"", "\"2\"", "\"bad\"", "1.0", "1.5",
            "{}", "[]", "2147483648", "-2147483649", "18446744073709551617"})
    void rejectsNonIntegerTraceVersions(String json) throws Exception {
        if ("missing".equals(json)) {
            trace.remove("traceVersion");
        } else {
            trace.set("traceVersion", MAPPER.readTree(json));
        }
        capturedAudit(1L, trace);
        assertBothReject("TRACE_NOT_REPLAYABLE");
    }

    @Test
    void verifiesDigestBeforeVersion() throws Exception {
        trace.put("traceVersion", "bad");
        capturedAudit(1L, trace).setTraceSha256("0".repeat(64));
        assertBothReject("TRACE_INTEGRITY_MISMATCH");
    }

    @Test
    void preservesUnreadableTraceError() throws Exception {
        trace.put("pricedAt", "invalid-instant");
        capturedAudit(1L, trace);
        assertBothReject("TRACE_UNREADABLE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "no status", "overflow"})
    void preservesMissingTraceOutcomes(String state) throws Exception {
        trace.put("traceVersion", "bad");
        PricingAuditLog audit = capturedAudit(1L, trace);
        audit.setTraceSha256("0".repeat(64));
        switch (state) {
            case "missing" -> audit.setCalculationTrace(null);
            case "no status" -> audit.setTraceStatus(null);
            case "overflow" -> audit.setTraceStatus(TraceStatus.OVERFLOW);
        }
        if ("overflow".equals(state)) {
            assertIncompleteEvidence("TRACE_NOT_REPLAYABLE", "CALCULATION_TRACE_STATUS_OVERFLOW");
        } else {
            assertIncompleteEvidence("TRACE_NOT_CAPTURED", "CALCULATION_TRACE_BODY");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"context", "pricedAt", "result"})
    void requiresBodyBeforeVersion(String field) throws Exception {
        trace.put("traceVersion", "bad");
        trace.putNull(field);
        capturedAudit(1L, trace);
        assertIncompleteEvidence("TRACE_NOT_REPLAYABLE", "REPLAYABLE_TRACE_INPUTS");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void acceptsHistoricalIntegersWithoutDigest(int version) throws Exception {
        trace.put("traceVersion", version);
        capturedAudit(1L, trace).setTraceSha256(null);
        when(pricing.replay(any(CalculationTrace.class)))
                .thenReturn(new PricingExecutionService.ReplayedCalculation(result, null));

        assertThat(service.replay(1L).outcome()).isEqualTo(CalculationReplayResult.Outcome.MATCH);
        var pinned = service.replay(1L, PINNED_VERSION_REEVALUATION);
        assertThat(pinned.outcome()).isEqualTo(ReplayOutcome.MATCH);
        assertThat(pinned.sha256Verified()).isFalse();
        verify(pricing, times(2)).replay(argThat(input -> input.traceVersion() == version));
        verifyNoMoreInteractions(pricing);
    }

    @Test
    void versionlessEvidenceRemainsReadable() throws Exception {
        trace.remove("traceVersion");
        PricingAuditLog audit = capturedAudit(1L, trace);
        capturedAudit(2L, trace);
        byte[] recorded = audit.getCalculationTrace().clone();
        assertThat(service.replay(1L, STORED_EVIDENCE).outcome()).isEqualTo(ReplayOutcome.MATCH);
        assertThat(service.compareAuditRevisions(1L, 2L).outcome()).isEqualTo(ReplayOutcome.MATCH);
        verifyNoInteractions(pricing);

        when(pricing.simulate(any())).thenReturn(result);
        var override = new ComparisonTermsOverride(null, null, null, null, "EUR", null);
        assertThat(service.replay(1L, CURRENT_CATALOG_COMPARISON, override).outcome()).isEqualTo(ReplayOutcome.MATCH);
        verify(pricing).simulate(argThat(context -> "EUR".equals(context.getCurrency())));
        verifyNoMoreInteractions(pricing);
        assertThat(audit.getCalculationTrace()).isEqualTo(recorded);
    }

    private void assertBothReject(String code) {
        assertAll(
                () -> assertTraceError(() -> service.replay(1L), code),
                () -> assertTraceError(() -> service.replay(1L, PINNED_VERSION_REEVALUATION), code),
                () -> verifyNoInteractions(pricing));
    }

    private void assertIncompleteEvidence(String legacyCode, String reason) {
        assertTraceError(() -> service.replay(1L), legacyCode);
        var pinned = service.replay(1L, PINNED_VERSION_REEVALUATION);
        assertThat(pinned.outcome()).isEqualTo(ReplayOutcome.INCOMPLETE_EVIDENCE);
        assertThat(pinned.missingHistoricalInputs()).containsExactly(reason);
        verifyNoInteractions(pricing);
    }

    private static void assertTraceError(ThrowingCallable operation, String code) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(BusinessException.class, error -> {
            assertThat(error.getStatus().value()).isEqualTo(422);
            assertThat(error.getErrorCode()).isEqualTo(code);
        });
    }

    private PricingAuditLog capturedAudit(long id, ObjectNode payload) throws Exception {
        if (!payload.has("result")) {
            payload.set("result", MAPPER.valueToTree(result));
        }
        byte[] json = MAPPER.writeValueAsBytes(payload);
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(json);
        }
        PricingAuditLog audit = PricingAuditLog.builder().id(id).quoteExternalId("Q-1082")
                .traceStatus(TraceStatus.CAPTURED).calculationTrace(compressed.toByteArray())
                .traceSha256(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json)))
                .build();
        when(audits.findById(id)).thenReturn(Optional.of(audit));
        return audit;
    }
}
