package com.opencrm.pricing.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.lines.LineWaterfall;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.pricing.waterfall.PricingWaterfall;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Explains persisted calculations; never executes today's rules against historical input. */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WaterfallExplainService {
    private final PricingAuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;

    public PricingWaterfall explain(String quoteExternalId, Long auditId) {
        PricingAuditLog audit = loadAudit(quoteExternalId, auditId);
        return explainFromAudit(audit, decodeCalculationTraceResult(audit));
    }

    /**
     * Recorded steps attributed to one priced line (zero-based index into the quote's lines), in recorded order.
     * Quote-level totals are not included.
     *
     * <p>When the quote waterfall carries steps attributed to {@code lineIndex} (e.g. ramp lines), those recorded
     * steps are returned unchanged. When it does not (e.g. flat lines priced via {@code /api/v1/pricing/execute}),
     * the line's attributed steps ({@code LIST_PRICE}, optional adjustments, {@code NET_PRICE}) are derived from the
     * audit row's recorded {@link PricingResult#getLineResults()} (preferring the captured {@link CalculationTrace}
     * and falling back to {@code outputSnapshot}), preserving {@link java.math.BigDecimal} scale (DRG-979) and
     * emitting no cost-basis metadata (DRG-981). Out-of-range indices and legacy audit rows carrying neither
     * {@code lineIndex}-attributed steps nor recorded {@code lineResults} throw {@link ResourceNotFoundException} (404).
     */
    public PricingWaterfall explainLine(String quoteExternalId, Long auditId, int lineIndex) {
        PricingAuditLog audit = loadAudit(quoteExternalId, auditId);
        PricingResult traceResult = decodeCalculationTraceResult(audit);
        PricingWaterfall waterfall = explainFromAudit(audit, traceResult);
        if (lineIndex < 0) {
            throw new ResourceNotFoundException("Pricing waterfall line " + lineIndex + " for quote " + quoteExternalId);
        }
        List<PricingWaterfallStep> lineSteps = waterfall.getSteps().stream()
                .filter(step -> step != null && step.getLineIndex() != null && step.getLineIndex() == lineIndex)
                .toList();
        if (!lineSteps.isEmpty()) {
            // Quote-level totals/approval are deliberately omitted: they do not describe a single line.
            return PricingWaterfall.builder().steps(lineSteps).build();
        }
        PricingResult recordedResult = resolveRecordedResult(audit, traceResult);
        if (recordedResult != null && recordedResult.getLineResults() != null) {
            List<PricingLineResult> lineResults = recordedResult.getLineResults();
            if (lineIndex >= lineResults.size()) {
                throw new ResourceNotFoundException("Pricing waterfall line " + lineIndex + " for quote " + quoteExternalId);
            }
            List<PricingWaterfallStep> derived = LineWaterfall.steps(
                    lineIndex, lineResults.get(lineIndex), waterfall.getSteps());
            return PricingWaterfall.builder().steps(derived).build();
        }
        boolean lineKnown = waterfall.getSteps().stream()
                .anyMatch(step -> step != null && step.getLineIndex() != null && step.getLineIndex() >= lineIndex);
        if (!lineKnown) {
            throw new ResourceNotFoundException("Pricing waterfall line " + lineIndex + " for quote " + quoteExternalId);
        }
        return PricingWaterfall.builder().steps(lineSteps).build();
    }

    /**
     * Explains every recorded line with an unambiguous {@code lineKey} ({@code index:sku} or
     * {@code index:sku#discriminator}) so multiple lines sharing the exact same SKU ({@code productExternalId})
     * are disambiguated cleanly without key collisions (T23 / DRG-1023 &amp; DRG-440). Emits zero cost metadata.
     */
    public List<DisambiguatedLineWaterfall> explainLinesDisambiguated(String quoteExternalId, Long auditId) {
        PricingAuditLog audit = loadAudit(quoteExternalId, auditId);
        PricingResult traceResult = decodeCalculationTraceResult(audit);
        PricingWaterfall waterfall = explainFromAudit(audit, traceResult);
        PricingResult recordedResult = resolveRecordedResult(audit, traceResult);
        if (recordedResult == null || recordedResult.getLineResults() == null) {
            return List.of();
        }
        List<PricingLineResult> lineResults = recordedResult.getLineResults();
        List<DisambiguatedLineWaterfall> results = new ArrayList<>(lineResults.size());
        for (int i = 0; i < lineResults.size(); i++) {
            final int lineIdx = i;
            PricingLineResult line = lineResults.get(i);
            List<PricingWaterfallStep> attributed = waterfall.getSteps().stream()
                    .filter(step -> step != null && step.getLineIndex() != null && step.getLineIndex() == lineIdx)
                    .toList();
            List<PricingWaterfallStep> steps = attributed.isEmpty()
                    ? LineWaterfall.steps(lineIdx, line, waterfall.getSteps())
                    : attributed;
            List<PricingWaterfallStep> roleSafeSteps = PricingAuditViews.isAdminCaller()
                    ? steps
                    : steps.stream().map(WaterfallExplainService::sanitizeStepForNonAdmin).toList();
            String discriminator = CalculationReplayService.extractLineDiscriminator(line);
            String lineKey = CalculationReplayService.lineKey(lineIdx, line);
            results.add(new DisambiguatedLineWaterfall(
                    lineIdx,
                    lineKey,
                    line.getProductExternalId(),
                    discriminator,
                    PricingWaterfall.builder().steps(roleSafeSteps).build()));
        }
        return List.copyOf(results);
    }

    private static PricingWaterfallStep sanitizeStepForNonAdmin(PricingWaterfallStep step) {
        if (step == null) {
            return null;
        }
        String safeDescription = step.getDescription() != null
                && PricingAuditViews.isCostOrMarginReason(step.getDescription())
                ? PricingAuditViews.SANITIZED_POLICY_REASON
                : step.getDescription();
        String safeReason = step.getReason() != null
                && PricingAuditViews.isCostOrMarginReason(step.getReason())
                ? PricingAuditViews.SANITIZED_POLICY_REASON
                : step.getReason();
        return PricingWaterfallStep.builder()
                .stepType(step.getStepType())
                .description(safeDescription)
                .amount(step.getAmount())
                .runningTotal(step.getRunningTotal())
                .ruleId(step.getRuleId())
                .ruleName(step.getRuleName())
                .lineIndex(step.getLineIndex())
                .productExternalId(step.getProductExternalId())
                .revision(step.getRevision())
                .reason(safeReason)
                .build();
    }

    public record DisambiguatedLineWaterfall(
            int lineIndex,
            String lineKey,
            String productExternalId,
            String lineDiscriminator,
            PricingWaterfall waterfall) {
    }

    private PricingAuditLog loadAudit(String quoteExternalId, Long auditId) {
        if (auditId != null) {
            return auditLogRepository.findById(auditId)
                    .filter(row -> quoteExternalId.equals(row.getQuoteExternalId()))
                    .orElseThrow(() -> new ResourceNotFoundException("Pricing waterfall for quote " + quoteExternalId));
        }
        // ID breaks timestamp ties deterministically (fixed clocks can produce identical instants).
        return auditLogRepository.findByQuoteExternalIdOrderByExecutedAtDesc(quoteExternalId).stream()
                .max(Comparator.comparing((PricingAuditLog pricingAuditLog) -> pricingAuditLog.getExecutedAt(), Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(pricingAuditLog -> pricingAuditLog.getId(), Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElseThrow(() -> new ResourceNotFoundException("Pricing waterfall for quote " + quoteExternalId));
    }

    private PricingWaterfall explainFromAudit(PricingAuditLog audit, PricingResult traceResult) {
        PricingWaterfall recorded = traceResult == null ? null : traceResult.getWaterfall();
        if (recorded != null && recorded.getSteps() != null) {
            return recorded;
        }
        try {
            // A cost-basis row stores {"margin":..,"waterfall":..}; waterfallOnly unwraps it (DRG-981) and drops cost keys.
            String trace = audit.getWaterfallTrace() == null || audit.getWaterfallTrace().isBlank()
                    ? null : PricingAuditViews.waterfallOnly(audit.getWaterfallTrace());
            if (audit.getWaterfallTrace() != null && !audit.getWaterfallTrace().isBlank() && trace == null) {
                throw new BusinessException("Recorded pricing waterfall is missing", "AUDIT_WATERFALL_INVALID");
            }
            PricingWaterfall waterfall = trace != null
                    ? objectMapper.readValue(trace, PricingWaterfall.class)
                    : objectMapper.readValue(audit.getOutputSnapshot(), PricingResult.class).getWaterfall();
            if (waterfall == null || waterfall.getSteps() == null) {
                throw new BusinessException("Recorded pricing waterfall is missing", "AUDIT_WATERFALL_INVALID");
            }
            return waterfall; // Array/list order is the recorded execution order, not step-type order.
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new BusinessException("Recorded pricing waterfall is unreadable", "AUDIT_WATERFALL_INVALID");
        }
    }

    /**
     * The {@link PricingResult} of a row's compressed calculation trace (DRG-311), or null when the row has none:
     * written before V18, overflowed to a header, or unreadable. Those rows are read from their text columns as before,
     * which every row still carries.
     */
    private PricingResult decodeCalculationTraceResult(PricingAuditLog audit) {
        if (audit.getCalculationTrace() == null || audit.getTraceStatus() != TraceStatus.CAPTURED) {
            return null;
        }
        try {
            CalculationTrace trace = new CalculationTraceCodec(objectMapper).decode(audit.getCalculationTrace());
            return trace.result();
        } catch (BusinessException e) {
            log.warn("Pricing audit {} has an unreadable calculation trace; explaining from its text columns",
                    audit.getId());
            return null;
        }
    }

    private PricingResult resolveRecordedResult(PricingAuditLog audit, PricingResult traceResult) {
        if (traceResult != null && traceResult.getLineResults() != null) {
            return traceResult;
        }
        String snapshot = audit.getOutputSnapshot();
        if (snapshot == null || snapshot.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readerFor(PricingResult.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(snapshot);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            log.warn("Pricing audit {} has an unreadable output_snapshot for flat-line derivation", audit.getId());
            return null;
        }
    }
}
