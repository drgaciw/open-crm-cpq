package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * DRG-972 / DRG-1023 / DRG-440: picks the audit and replay view shape solely from the trusted security context.
 * {@code Admin} gets cost-bearing evidence; every other caller (including {@code CPQ.User}, approval tiers, service
 * tokens, and anonymous/missing callers) gets cost-free views with zero cost leakage in snapshots, diffs,
 * explanations, approval reasons, or error text. No caller-supplied boolean can authorize cost disclosure.
 */
@Component
public class PricingAuditViews {

    private static final String ADMIN_AUTHORITY = EntraRoleAuthorities.authorityFor("Admin");
    public static final String SANITIZED_POLICY_REASON = "POLICY_REVIEW_REQUIRED";

    /**
     * Keys that are cost or cost-derived margin wherever they appear in a snapshot. The generic names {@code cost}
     * and {@code components} are deliberately absent: they occur only inside the {@code margin} subtree (removed
     * whole) and can also be caller input, such as bundle components, which must survive.
     */
    static final Set<String> COST_KEYS = Set.of("margin", "marginGovernance", "marginFloor", "marginFraction",
            "marginPercent", "estimatedMarginPct", "marginSource", "quoteMarginFraction", "unitCost",
            "costAsOf", "costBasisAsOf", "missingCostReason", "floorPrice", "ceilingPrice", "floorPct",
            "targetPct", "ceilingPct", "marginPct", "marginImpact", "costComponents", "absoluteFloorPrice");

    /**
     * An allowlist for {@code financialMetrics}, the one snapshot object that mixes cost-derived and ordinary
     * figures: a field added to it later is withheld until it is listed here (a drift test pins the class).
     */
    static final Set<String> FINANCIAL_METRICS_ALLOWED = Set.of("arr", "tcv", "acv", "exitArr", "clv", "churnScore",
            "discountRate", "totalDiscount", "totalSurcharge", "priceMultiplier");

    private static final Set<String> REASON_ARRAY_KEYS = Set.of("explanationCodes", "approvalReasons", "reasons");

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

    /** True ONLY when the verified security-context caller holds {@code Admin} authority. */
    public static boolean isAdminCaller() {
        return SecurityUtils.getCurrentCaller().map(c -> c.hasAuthority(ADMIN_AUTHORITY)).orElse(false);
    }

    /** True if a reason/explanation string references cost basis, unit cost, or margin floors. */
    public static boolean isCostOrMarginReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return false;
        }
        String upper = reason.toUpperCase(Locale.ROOT);
        return upper.contains("COST_MISSING")
                || upper.contains("COST_CURRENCY_MISMATCH")
                || upper.contains("COST_BASIS")
                || upper.contains("UNIT_COST")
                || upper.contains("UNITCOST")
                || upper.contains("MARGIN_BELOW_FLOOR")
                || upper.contains("ABSOLUTE_MARGIN_FLOOR")
                || upper.contains("MARGIN_FLOOR")
                || upper.contains("MARGIN_FRACTION")
                || upper.contains("GUIDANCE_BELOW_FLOOR")
                || upper.contains("GUIDANCE_ABOVE_CEILING")
                || upper.contains("(COST ")
                || upper.contains("MARGIN");
    }

    /**
     * Sanitizes an explanation or approval reason for non-Admin callers so cost/margin details never leak.
     * Non-cost commercial reasons (e.g. discount or volume codes) pass through unchanged.
     */
    public static String sanitizeReasonForNonAdmin(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        return isCostOrMarginReason(reason) ? SANITIZED_POLICY_REASON : reason;
    }

    /**
     * Deep-copies and strips cost/margin keys and cost-bearing reason strings from a JSON tree when the current
     * trusted security-context caller is not {@code Admin}. Preserves exact BigDecimal scale.
     */
    public static JsonNode redactJsonNodeForCaller(JsonNode node) {
        return redactJsonNodeInternal(node, isAdminCaller());
    }

    /**
     * Redacts cost/margin fields in a {@link CalculationReplayResult} using the trusted security context ONLY,
     * dropping any diff row whose role-filtered {@code recorded} and {@code replayed} payloads are identical so
     * cost-only changes never surface as Sales-visible trace/diff rows.
     */
    public static CalculationReplayResult redactReplayResultForCaller(CalculationReplayResult result) {
        if (result == null || isAdminCaller()) {
            return result;
        }
        List<CalculationReplayResult.ElementDifference> filtered = result.differences().stream()
                .filter(diff -> !isCostElement(diff.element()))
                .map(diff -> new CalculationReplayResult.ElementDifference(
                        diff.element(),
                        redactDiffElementNode(diff.element(), diff.recorded()),
                        redactDiffElementNode(diff.element(), diff.replayed())))
                .filter(diff -> !CalculationReplayService.exactlyEqual(diff.recorded(), diff.replayed()))
                .toList();
        CalculationReplayResult.Outcome outcome = filtered.isEmpty()
                ? CalculationReplayResult.Outcome.MATCH
                : CalculationReplayResult.Outcome.MISMATCH;
        return new CalculationReplayResult(
                result.auditId(),
                result.auditUuid(),
                outcome,
                result.configHash(),
                result.priceBookVersion(),
                result.procedureVersion(),
                result.replayedProcedureVersion(),
                result.elementsCompared(),
                filtered);
    }

    private static boolean isCostElement(String element) {
        if (element == null || element.isBlank()) {
            return false;
        }
        String root = element.split("[.\\[]", 2)[0];
        return COST_KEYS.contains(element) || COST_KEYS.contains(root);
    }

    private static JsonNode redactDiffElementNode(String element, JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        if ("financialMetrics".equals(element) && node.isObject()) {
            JsonNode copy = node.deepCopy();
            strip(copy);
            ((ObjectNode) copy).retain(FINANCIAL_METRICS_ALLOWED);
            return copy;
        }
        if (REASON_ARRAY_KEYS.contains(element) && node.isArray()) {
            return sanitizeReasonArrayNode((ArrayNode) node);
        }
        return redactJsonNodeInternal(node, false);
    }

    private static ArrayNode sanitizeReasonArrayNode(ArrayNode array) {
        Set<String> sanitized = new LinkedHashSet<>();
        for (JsonNode entry : array) {
            if (entry != null && entry.isTextual()) {
                String clean = sanitizeReasonForNonAdmin(entry.asText());
                if (clean != null) {
                    sanitized.add(clean);
                }
            }
        }
        ArrayNode replacement = MAPPER.createArrayNode();
        sanitized.forEach(replacement::add);
        return replacement;
    }

    /** Package-private internal helper invoked only after evaluating {@link #isAdminCaller()}. */
    static JsonNode redactJsonNodeInternal(JsonNode node, boolean isAdmin) {
        if (node == null || node.isNull() || isAdmin) {
            return node;
        }
        JsonNode copy = node.deepCopy();
        strip(copy);
        return copy;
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
            for (String reasonKey : REASON_ARRAY_KEYS) {
                JsonNode arr = object.get(reasonKey);
                if (arr != null && arr.isArray()) {
                    Set<String> sanitized = new LinkedHashSet<>();
                    for (JsonNode entry : arr) {
                        if (entry != null && entry.isTextual()) {
                            String clean = sanitizeReasonForNonAdmin(entry.asText());
                            if (clean != null) {
                                sanitized.add(clean);
                            }
                        }
                    }
                    ArrayNode replacement = object.arrayNode();
                    sanitized.forEach(replacement::add);
                    object.set(reasonKey, replacement);
                }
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
