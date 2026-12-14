package com.opencrm.pricing.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.waterfall.PricingResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * ReplayCalculation(auditId) (DRG-311 AC2): re-executes a recorded calculation from its trace and compares every
 * price element with the recorded one.
 *
 * <p>A price element is one line result ({@code lineResults[i]}), one waterfall step ({@code waterfall.steps[i]}),
 * the waterfall totals ({@code waterfall}), and each other result field (financial metrics, approval state and tier,
 * explanation codes, success). Elements are identical when their JSON trees are equal with exact decimals: the
 * value and the scale ({@code 10.5} is not {@code 10.50}). {@code executionTimeMs} is not a price element.
 *
 * <p>Read-only: the replay writes no audit row, so it never looks like a live pricing.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CalculationReplayService {

    private static final Set<String> NOT_PRICE_ELEMENTS = Set.of("executionTimeMs");

    private final PricingAuditLogRepository auditLogRepository;
    private final PricingExecutionService pricingExecutionService;
    private final ObjectMapper objectMapper;

    public CalculationReplayResult replay(Long auditId) {
        PricingAuditLog audit = auditLogRepository.findById(auditId)
                .orElseThrow(() -> new ResourceNotFoundException("Pricing audit", auditId));
        if (audit.getCalculationTrace() == null || audit.getTraceStatus() == null) {
            throw new BusinessException("Pricing audit " + auditId + " was recorded without a calculation trace",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_CAPTURED");
        }
        if (audit.getTraceStatus() != TraceStatus.CAPTURED) {
            throw new BusinessException("Pricing audit " + auditId + " kept only the header of its calculation trace ("
                    + audit.getTraceStatus() + ")", HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }
        CalculationTraceCodec codec = new CalculationTraceCodec(objectMapper);
        CalculationTrace trace = codec.decode(audit.getCalculationTrace());
        JsonNode recorded = codec.decodeTree(audit.getCalculationTrace()).get("result");
        if (!trace.replayable() || recorded == null || recorded.isNull()) {
            throw new BusinessException("Pricing audit " + auditId + " has no replayable calculation trace",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }

        PricingExecutionService.ReplayedCalculation replayed = pricingExecutionService.replay(trace);
        Comparison comparison = compare(objectMapper, recorded, replayed.result());
        return new CalculationReplayResult(audit.getId(), audit.getUuid(),
                comparison.differences().isEmpty() ? CalculationReplayResult.Outcome.MATCH
                        : CalculationReplayResult.Outcome.MISMATCH,
                trace.configHash(), trace.priceBookVersion(), trace.procedureVersion(), replayed.procedureVersion(),
                comparison.elementsCompared(), comparison.differences());
    }

    /** The outcome of comparing a recorded result tree with a replayed result. */
    record Comparison(int elementsCompared, List<CalculationReplayResult.ElementDifference> differences) {
    }

    /** Compares the recorded result tree with the replayed result, element by element, with exact decimals. */
    static Comparison compare(ObjectMapper objectMapper, JsonNode recorded, PricingResult replayed) {
        JsonNode replayedTree;
        try {
            replayedTree = CalculationTraceCodec.exactTreeReader(objectMapper)
                    .readTree(objectMapper.writeValueAsString(replayed));
        } catch (JsonProcessingException e) {
            throw new BusinessException("Replayed calculation could not be compared", "TRACE_REPLAY_FAILED");
        }
        Map<String, JsonNode> before = elements(recorded);
        Map<String, JsonNode> after = elements(replayedTree);
        Set<String> names = new LinkedHashSet<>(before.keySet());
        names.addAll(after.keySet());
        List<CalculationReplayResult.ElementDifference> differences = new ArrayList<>();
        for (String name : names) {
            JsonNode left = before.get(name);
            JsonNode right = after.get(name);
            if (!exactlyEqual(left, right)) {
                differences.add(new CalculationReplayResult.ElementDifference(name, left, right));
            }
        }
        return new Comparison(names.size(), differences);
    }

    /**
     * Deep equality in which numbers compare by value and scale ({@code 10.5} is not {@code 10.50}), whatever
     * {@link JsonNode#equals} does for decimal nodes.
     */
    static boolean exactlyEqual(JsonNode left, JsonNode right) {
        if (left == null || right == null) {
            return left == right;
        }
        if (left.isNumber() && right.isNumber()) {
            return left.decimalValue().equals(right.decimalValue());
        }
        if (left.isObject() && right.isObject()) {
            if (left.size() != right.size()) {
                return false;
            }
            Iterator<Map.Entry<String, JsonNode>> fields = left.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (!right.has(field.getKey()) || !exactlyEqual(field.getValue(), right.get(field.getKey()))) {
                    return false;
                }
            }
            return true;
        }
        if (left.isArray() && right.isArray()) {
            if (left.size() != right.size()) {
                return false;
            }
            for (int i = 0; i < left.size(); i++) {
                if (!exactlyEqual(left.get(i), right.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return Objects.equals(left, right);
    }

    /** The price elements of a result tree, by name, null fields omitted. */
    private static Map<String, JsonNode> elements(JsonNode result) {
        Map<String, JsonNode> elements = new LinkedHashMap<>();
        if (result == null || !result.isObject()) {
            return elements;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = result.properties().iterator();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String name = field.getKey();
            JsonNode value = field.getValue();
            if (NOT_PRICE_ELEMENTS.contains(name) || value == null || value.isNull()) {
                continue;
            }
            if ("lineResults".equals(name) && value.isArray()) {
                for (int i = 0; i < value.size(); i++) {
                    elements.put("lineResults[" + i + "]", value.get(i));
                }
            } else if ("waterfall".equals(name) && value.isObject()) {
                ObjectNode totals = ((ObjectNode) value).deepCopy();
                JsonNode steps = totals.remove("steps");
                if (steps != null && steps.isArray()) {
                    for (int i = 0; i < steps.size(); i++) {
                        elements.put("waterfall.steps[" + i + "]", steps.get(i));
                    }
                }
                elements.put("waterfall", totals);
            } else {
                elements.put(name, value);
            }
        }
        return elements;
    }
}
