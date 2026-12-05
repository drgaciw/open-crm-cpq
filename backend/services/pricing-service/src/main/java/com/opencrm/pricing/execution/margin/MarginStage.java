package com.opencrm.pricing.execution.margin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.waterfall.FinancialMetrics;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.pricing.waterfall.PricingWaterfall;
import com.opencrm.rules.engine.RulesEngine;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The cost-basis margin step of pricing execution (DRG-438 / DRG-526), kept out of
 * {@code PricingExecutionService} so that class carries one small hook. It exists only when
 * {@code opencrm.pricing.margin.source=cost-basis}; under {@code placeholder} the service holds none and nothing here
 * runs.
 *
 * <p>The step finds a replay of the same input among the quote's earlier cost-basis audit rows, derives margin per line
 * and ramp period, replaces the placeholder in the financial metrics, applies governance, and builds the audit trace
 * that pins the cost rows used.
 */
@Slf4j
public final class MarginStage {

    /** The replay candidate window: the newest cost-basis audit rows of a quote, as the repository query bounds it. */
    public static final int REPLAY_WINDOW = 20;

    /**
     * Every cost-basis audit trace starts with this prefix, which no plain waterfall trace does. The replay query
     * filters on it, so placeholder rows cannot fill the window.
     */
    public static final String TRACE_PREFIX = "{\"margin\":";

    private final CostBasisMarginEvaluator evaluator;
    private final MarginGovernance governance = new MarginGovernance();
    private final PricingAuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;

    public MarginStage(CostBasisMarginEvaluator evaluator, PricingAuditLogRepository auditLogRepository,
                       ObjectMapper objectMapper) {
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.auditLogRepository = auditLogRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Derives and governs margin for the priced lines.
     *
     * @param products the authoritative catalog products by external id; their types decide the floor's scope
     * @return the assessment, which {@link #trace} records with the audit
     */
    public MarginAssessment apply(PricingContext context, PricingResult result, List<PricingLineResult> lines,
                                  Map<String, PricingProduct> products, FinancialMetrics metrics,
                                  MetricsCalculator metricsCalculator, RulesEngine rules) throws JsonProcessingException {
        return apply(context, result, lines, products, metrics, metricsCalculator, rules, null);
    }

    /**
     * As {@link #apply(PricingContext, PricingResult, List, Map, FinancialMetrics, MetricsCalculator, RulesEngine)},
     * with the margin judged on {@code asOf} when it is not null (a DRG-311 trace replay passes its recorded pricing
     * date); null keeps the evaluator's own clock, as a live execution does.
     */
    public MarginAssessment apply(PricingContext context, PricingResult result, List<PricingLineResult> lines,
                                  Map<String, PricingProduct> products, FinancialMetrics metrics,
                                  MetricsCalculator metricsCalculator, RulesEngine rules, LocalDate asOf)
            throws JsonProcessingException {
        MarginAssessment replayOf = findReplay(context);
        MarginAssessment assessment = asOf == null
                ? evaluator.assess(context, lines, replayOf)
                : evaluator.assess(context, lines, replayOf, asOf);
        metricsCalculator.applyCostBasisMargin(metrics, assessment);
        Map<String, String> types = new HashMap<>();
        products.forEach((id, product) -> {
            if (product.getProductType() != null) {
                types.put(id, product.getProductType().name());
            }
        });
        governance.evaluate(result, assessment, rules, context.getCurrency(), types);
        return assessment;
    }

    /**
     * The audit {@code waterfall_trace} of a cost-basis execution: the margin first (see {@link #TRACE_PREFIX}), with
     * the waterfall beside it. The margin names, per line and period, the exact cost row used: product, component
     * amounts, version and effective date.
     */
    public String trace(MarginAssessment assessment, PricingWaterfall waterfall) throws JsonProcessingException {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("margin", assessment);
        trace.put("waterfall", waterfall);
        return objectMapper.writeValueAsString(trace);
    }

    /**
     * A replay is a re-execution of input identical to an earlier cost-basis execution of the same quote. It returns
     * the cost and margin recorded then, not the current cost basis, so a later cost version cannot change it. Any
     * change to the input prices on the current cost basis. The evaluator still refuses the candidate unless every
     * recorded cost was present and is fresh today (M1).
     */
    private MarginAssessment findReplay(PricingContext context) throws JsonProcessingException {
        if (context.getQuoteExternalId() == null) {
            return null;
        }
        List<PricingAuditLog> prior = auditLogRepository
                .findTop20ByQuoteExternalIdAndWaterfallTraceStartingWithOrderByExecutedAtDescIdDesc(
                        context.getQuoteExternalId(), TRACE_PREFIX);
        if (prior == null || prior.isEmpty()) {
            return null;
        }
        // Exact decimals: a recorded unit cost must not pass through a double on its way back.
        ObjectReader exact = objectMapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        JsonNode input = exact.readValue(objectMapper.writeValueAsString(context));
        for (PricingAuditLog audit : prior) {
            if (audit.getWaterfallTrace() == null || audit.getInputSnapshot() == null) {
                continue;
            }
            try {
                if (!input.equals(exact.readValue(audit.getInputSnapshot()))) {
                    continue;
                }
                JsonNode margin = exact.<JsonNode>readValue(audit.getWaterfallTrace()).get("margin");
                if (margin == null || !MarginSource.COST_BASIS.wireValue().equals(margin.path("source").asText())) {
                    continue;
                }
                return objectMapper.treeToValue(margin, MarginAssessment.class).withReplayedFrom(audit.getUuid());
            } catch (JsonProcessingException ex) {
                log.warn("Ignoring unreadable pricing audit {} for margin replay: {}", audit.getUuid(), ex.getMessage());
            }
        }
        return null;
    }
}
