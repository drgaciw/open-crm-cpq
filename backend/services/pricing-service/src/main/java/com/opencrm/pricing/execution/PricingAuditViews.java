package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * DRG-972: picks the audit shape for the caller. Admin gets the stored record as before. Every other caller, a service
 * token and a request with no verified caller included, gets {@link PricingAuditEntryDto}, which has no cost basis,
 * no unit cost and no margin. The DTO is built by omission: the waterfall of a cost-basis trace is kept and its
 * {@code margin} part dropped, and cost and margin keys are removed from the snapshots. A snapshot that cannot be
 * parsed is withheld rather than passed through. The raw calculation trace is not part of either shape.
 */
@Component
public class PricingAuditViews {

    private static final String ADMIN_AUTHORITY = EntraRoleAuthorities.authorityFor("Admin");

    /**
     * Keys that are cost or cost-derived margin wherever they appear in a snapshot. The generic names {@code cost}
     * and {@code components} are deliberately absent: they occur only inside the {@code margin} subtree (removed
     * whole) and can also be caller input, such as bundle components, which must survive.
     */
    static final Set<String> COST_KEYS = Set.of("margin", "marginGovernance", "marginFraction",
            "marginPercent", "estimatedMarginPct", "marginSource", "quoteMarginFraction", "unitCost",
            "costAsOf", "costBasisAsOf", "missingCostReason");

    /**
     * An allowlist for {@code financialMetrics}, the one snapshot object that mixes cost-derived and ordinary
     * figures: a field added to it later is withheld until it is listed here (a drift test pins the class).
     */
    static final Set<String> FINANCIAL_METRICS_ALLOWED = Set.of("arr", "tcv", "acv", "exitArr", "clv", "churnScore",
            "discountRate", "totalDiscount", "totalSurcharge", "priceMultiplier");

    private static final ObjectMapper MAPPER = com.fasterxml.jackson.databind.json.JsonMapper.builder()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            // Without this a BigDecimal node drops trailing zeros: 99.10 would be served as 99.1.
            .disable(com.fasterxml.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    public List<?> forCaller(List<PricingAuditLog> logs) {
        if (isAdminCaller()) {
            return logs;
        }
        return logs.stream().map(PricingAuditViews::withoutCost).toList();
    }

    /** True only when the verified caller holds {@code Admin} authority (DRG-972 / DRG-1023). */
    public static boolean isAdminCaller() {
        return SecurityUtils.getCurrentCaller().map(c -> c.hasAuthority(ADMIN_AUTHORITY)).orElse(false);
    }

    /**
     * Deep-copies and strips cost/margin keys from a JSON tree when {@code allowCost} is {@code false}, preserving
     * exact BigDecimal scale (DRG-1023 / DRG-440 role-filtered replay and advisory views).
     */
    public static JsonNode redactJsonNode(JsonNode node, boolean allowCost) {
        if (node == null || node.isNull() || allowCost) {
            return node;
        }
        JsonNode copy = node.deepCopy();
        strip(copy);
        return copy;
    }

    /** Redacts cost/margin fields in a {@link CalculationReplayResult} according to the current caller's role. */
    public static CalculationReplayResult redactReplayResultForCaller(CalculationReplayResult result) {
        return redactReplayResult(result, isAdminCaller());
    }

    /** Redacts cost/margin fields in every diff entry of a {@link CalculationReplayResult} when {@code !allowCost}. */
    public static CalculationReplayResult redactReplayResult(CalculationReplayResult result, boolean allowCost) {
        if (result == null || allowCost) {
            return result;
        }
        List<CalculationReplayResult.ElementDifference> redacted = result.differences().stream()
                .map(diff -> new CalculationReplayResult.ElementDifference(
                        diff.element(),
                        redactJsonNode(diff.recorded(), false),
                        redactJsonNode(diff.replayed(), false)))
                .toList();
        return new CalculationReplayResult(
                result.auditId(),
                result.auditUuid(),
                result.outcome(),
                result.configHash(),
                result.priceBookVersion(),
                result.procedureVersion(),
                result.replayedProcedureVersion(),
                result.elementsCompared(),
                redacted);
    }

    static PricingAuditEntryDto withoutCost(PricingAuditLog log) {
        return new PricingAuditEntryDto(log.getId(), log.getUuid(), log.getQuoteExternalId(),
                log.getCustomerExternalId(), log.getRuleSetId(), scrub(log.getInputSnapshot()),
                scrub(log.getOutputSnapshot()), waterfallOnly(log.getWaterfallTrace()), log.getRulesFired(),
                log.getExecutionTimeMs(), log.getExecutedAt(), log.getExecutedBy(), log.getConfigHash(),
                log.getPriceBookVersion(), log.getProcedureVersion(),
                log.getTraceStatus() == null ? null : log.getTraceStatus().name());
    }

    /**
     * A cost-basis trace is {@code {"margin":..,"waterfall":..}}; only the waterfall is served, with cost keys
     * scrubbed and decimal scale kept. Also used by {@link WaterfallExplainService} (DRG-981).
     */
    static String waterfallOnly(String trace) {
        JsonNode root = parse(trace);
        if (root == null) {
            return null;
        }
        if (root.isObject() && root.has("margin")) {
            JsonNode waterfall = root.get("waterfall");
            return waterfall == null ? null : scrub(waterfall);
        }
        return scrub(root);
    }

    private static String scrub(String json) {
        JsonNode root = parse(json);
        return root == null ? null : scrub(root);
    }

    private static String scrub(JsonNode root) {
        JsonNode copy = root.deepCopy();
        strip(copy);
        return copy.toString();
    }

    private static void strip(JsonNode node) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            object.remove(COST_KEYS);
            JsonNode metrics = object.get("financialMetrics");
            if (metrics != null && metrics.isObject()) {
                ((ObjectNode) metrics).retain(FINANCIAL_METRICS_ALLOWED);
            }
            for (Iterator<JsonNode> it = object.elements(); it.hasNext(); ) {
                strip(it.next());
            }
        } else if (node.isArray()) {
            for (Iterator<JsonNode> it = node.elements(); it.hasNext(); ) {
                strip(it.next());
            }
        }
    }

    private static JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception unreadable) {
            return null;
        }
    }
}
