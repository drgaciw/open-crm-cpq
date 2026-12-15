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
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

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

    /**
     * Explicit A10 / T23 three-mode replay respecting caller cost visibility (DRG-1023 &amp; DRG-440):
     * <ul>
     *   <li>{@link ReplayMode#STORED_EVIDENCE}: verifies and inspects recorded audit evidence with zero execution.</li>
     *   <li>{@link ReplayMode#PINNED_VERSION_REEVALUATION}: re-evaluates at pinned clock, pricebook, and contracted
     *       prices with identical-SKU line disambiguation.</li>
     *   <li>{@link ReplayMode#CURRENT_CATALOG_COMPARISON}: deep-copies recorded context and runs read-only
     *       {@code simulate} against current catalog/pricebook/rules under a separate comparison revision ID without
     *       mutating the recorded audit entry.</li>
     * </ul>
     */
    public ModeReplayResult replay(Long auditId, ReplayMode mode) {
        return replay(auditId, mode, PricingAuditViews.isAdminCaller());
    }

    public ModeReplayResult replay(Long auditId, ReplayMode mode, boolean allowCost) {
        Objects.requireNonNull(mode, "mode");
        PricingAuditLog audit = auditLogRepository.findById(auditId)
                .orElseThrow(() -> new ResourceNotFoundException("Pricing audit", auditId));
        return switch (mode) {
            case STORED_EVIDENCE -> replayStoredEvidence(audit, allowCost);
            case PINNED_VERSION_REEVALUATION -> replayPinnedVersion(audit, allowCost);
            case CURRENT_CATALOG_COMPARISON -> replayCurrentCatalogComparison(audit, allowCost);
        };
    }

    /**
     * Compares two persisted audit revisions without executing pricing or mutating either audit record, disambiguating
     * identical-SKU lines and applying role-filtered cost redaction when {@code !allowCost}.
     */
    public ModeReplayResult compareAuditRevisions(Long baseAuditId, Long comparisonAuditId, boolean allowCost) {
        PricingAuditLog base = auditLogRepository.findById(baseAuditId)
                .orElseThrow(() -> new ResourceNotFoundException("Pricing audit", baseAuditId));
        PricingAuditLog compared = auditLogRepository.findById(comparisonAuditId)
                .orElseThrow(() -> new ResourceNotFoundException("Pricing audit", comparisonAuditId));
        JsonNode leftTree = storedResultTree(base);
        JsonNode rightTree = storedResultTree(compared);
        Comparison comparison = compareTrees(leftTree, rightTree);
        List<String> lineKeys = collectDisambiguatedLineKeys(leftTree, rightTree);
        List<DisambiguatedLineDiff> lineDiffs = compareDisambiguatedLines(leftTree, rightTree, allowCost);
        List<CalculationReplayResult.ElementDifference> redactedDiffs = redactDiffs(comparison.differences(), allowCost);
        return new ModeReplayResult(
                base.getId(),
                base.getUuid(),
                ReplayMode.CURRENT_CATALOG_COMPARISON,
                redactedDiffs.isEmpty() ? CalculationReplayResult.Outcome.MATCH
                        : CalculationReplayResult.Outcome.MISMATCH,
                "rev-compare-" + base.getId() + "-vs-" + compared.getId(),
                false,
                verifyStoredSha256(base) && verifyStoredSha256(compared),
                base.getConfigHash(),
                base.getPriceBookVersion(),
                base.getProcedureVersion(),
                compared.getProcedureVersion(),
                comparison.elementsCompared(),
                redactedDiffs,
                lineKeys,
                lineDiffs,
                !allowCost);
    }

    private ModeReplayResult replayStoredEvidence(PricingAuditLog audit, boolean allowCost) {
        boolean shaVerified = verifyStoredSha256(audit);
        if (audit.getTraceStatus() == TraceStatus.CAPTURED
                && audit.getCalculationTrace() != null
                && audit.getTraceSha256() != null
                && !shaVerified) {
            throw new BusinessException("Stored calculation trace digest mismatch for audit " + audit.getId(),
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_INTEGRITY_MISMATCH");
        }
        JsonNode stored = storedResultTree(audit);
        Map<String, JsonNode> storedElements = elements(stored);
        List<String> lineKeys = collectDisambiguatedLineKeys(stored, stored);
        return new ModeReplayResult(
                audit.getId(),
                audit.getUuid(),
                ReplayMode.STORED_EVIDENCE,
                CalculationReplayResult.Outcome.MATCH,
                null,
                false,
                shaVerified,
                audit.getConfigHash(),
                audit.getPriceBookVersion(),
                audit.getProcedureVersion(),
                audit.getProcedureVersion(),
                storedElements.size(),
                List.of(),
                lineKeys,
                List.of(),
                !allowCost);
    }

    private ModeReplayResult replayPinnedVersion(PricingAuditLog audit, boolean allowCost) {
        DecodedReplayableTrace decoded = requireReplayableTrace(audit);
        PricingExecutionService.ReplayedCalculation replayed = pricingExecutionService.replay(decoded.trace());
        JsonNode replayedTree = toExactTree(objectMapper, replayed.result());
        Comparison comparison = compareTrees(decoded.recordedResult(), replayedTree);
        List<String> lineKeys = collectDisambiguatedLineKeys(decoded.recordedResult(), replayedTree);
        List<DisambiguatedLineDiff> lineDiffs = compareDisambiguatedLines(decoded.recordedResult(), replayedTree, allowCost);
        List<CalculationReplayResult.ElementDifference> redactedDiffs = redactDiffs(comparison.differences(), allowCost);
        return new ModeReplayResult(
                audit.getId(),
                audit.getUuid(),
                ReplayMode.PINNED_VERSION_REEVALUATION,
                redactedDiffs.isEmpty() ? CalculationReplayResult.Outcome.MATCH
                        : CalculationReplayResult.Outcome.MISMATCH,
                null,
                false,
                verifyStoredSha256(audit),
                decoded.trace().configHash(),
                decoded.trace().priceBookVersion(),
                decoded.trace().procedureVersion(),
                replayed.procedureVersion(),
                comparison.elementsCompared(),
                redactedDiffs,
                lineKeys,
                lineDiffs,
                !allowCost);
    }

    private ModeReplayResult replayCurrentCatalogComparison(PricingAuditLog audit, boolean allowCost) {
        DecodedReplayableTrace decoded = requireReplayableTrace(audit);
        PricingContext isolatedContext = objectMapper.convertValue(decoded.trace().context(), PricingContext.class);
        PricingResult simulated = pricingExecutionService.simulate(isolatedContext);
        JsonNode comparedTree = toExactTree(objectMapper, simulated);
        Comparison comparison = compareTrees(decoded.recordedResult(), comparedTree);
        List<String> lineKeys = collectDisambiguatedLineKeys(decoded.recordedResult(), comparedTree);
        List<DisambiguatedLineDiff> lineDiffs = compareDisambiguatedLines(decoded.recordedResult(), comparedTree, allowCost);
        List<CalculationReplayResult.ElementDifference> redactedDiffs = redactDiffs(comparison.differences(), allowCost);
        return new ModeReplayResult(
                audit.getId(),
                audit.getUuid(),
                ReplayMode.CURRENT_CATALOG_COMPARISON,
                redactedDiffs.isEmpty() ? CalculationReplayResult.Outcome.MATCH
                        : CalculationReplayResult.Outcome.MISMATCH,
                "cmp-" + audit.getId() + "-" + UUID.randomUUID(),
                false,
                verifyStoredSha256(audit),
                decoded.trace().configHash(),
                decoded.trace().priceBookVersion(),
                decoded.trace().procedureVersion(),
                "current-catalog-simulation",
                comparison.elementsCompared(),
                redactedDiffs,
                lineKeys,
                lineDiffs,
                !allowCost);
    }

    private DecodedReplayableTrace requireReplayableTrace(PricingAuditLog audit) {
        if (audit.getCalculationTrace() == null || audit.getTraceStatus() == null) {
            throw new BusinessException("Pricing audit " + audit.getId() + " was recorded without a calculation trace",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_CAPTURED");
        }
        if (audit.getTraceStatus() != TraceStatus.CAPTURED) {
            throw new BusinessException("Pricing audit " + audit.getId()
                    + " kept only the header of its calculation trace (" + audit.getTraceStatus() + ")",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }
        CalculationTraceCodec codec = new CalculationTraceCodec(objectMapper);
        CalculationTrace trace = codec.decode(audit.getCalculationTrace());
        JsonNode recorded = codec.decodeTree(audit.getCalculationTrace()).get("result");
        if (!trace.replayable() || recorded == null || recorded.isNull()) {
            throw new BusinessException("Pricing audit " + audit.getId() + " has no replayable calculation trace",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }
        return new DecodedReplayableTrace(trace, recorded);
    }

    private JsonNode storedResultTree(PricingAuditLog audit) {
        if (audit.getCalculationTrace() != null && audit.getTraceStatus() == TraceStatus.CAPTURED) {
            JsonNode traceResult = new CalculationTraceCodec(objectMapper)
                    .decodeTree(audit.getCalculationTrace()).get("result");
            if (traceResult != null && !traceResult.isNull()) {
                return traceResult;
            }
        }
        if (audit.getOutputSnapshot() != null && !audit.getOutputSnapshot().isBlank()) {
            try {
                return CalculationTraceCodec.exactTreeReader(objectMapper).readTree(audit.getOutputSnapshot());
            } catch (JsonProcessingException e) {
                throw new BusinessException("Recorded output snapshot is unreadable for audit " + audit.getId(),
                        HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_UNREADABLE");
            }
        }
        throw new BusinessException("Pricing audit " + audit.getId() + " has no stored pricing evidence",
                HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_CAPTURED");
    }

    private static boolean verifyStoredSha256(PricingAuditLog audit) {
        if (audit.getCalculationTrace() == null
                || audit.getTraceSha256() == null
                || audit.getTraceSha256().isBlank()
                || audit.getTraceStatus() != TraceStatus.CAPTURED) {
            return false;
        }
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(audit.getCalculationTrace()))) {
            byte[] inflated = in.readNBytes(CalculationTraceCodec.MAX_UNCOMPRESSED_BYTES + 1);
            if (inflated.length > CalculationTraceCodec.MAX_UNCOMPRESSED_BYTES) {
                return false;
            }
            String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(inflated));
            return actual.equals(audit.getTraceSha256());
        } catch (IOException | NoSuchAlgorithmException e) {
            return false;
        }
    }

    private static List<CalculationReplayResult.ElementDifference> redactDiffs(
            List<CalculationReplayResult.ElementDifference> diffs, boolean allowCost) {
        if (allowCost) {
            return diffs;
        }
        return diffs.stream()
                .map(diff -> new CalculationReplayResult.ElementDifference(
                        diff.element(),
                        PricingAuditViews.redactJsonNode(diff.recorded(), false),
                        PricingAuditViews.redactJsonNode(diff.replayed(), false)))
                .toList();
    }

    private static List<String> collectDisambiguatedLineKeys(JsonNode left, JsonNode right) {
        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(indexLinesByDisambiguatedKey(left).keySet());
        keys.addAll(indexLinesByDisambiguatedKey(right).keySet());
        return List.copyOf(keys);
    }

    private static List<DisambiguatedLineDiff> compareDisambiguatedLines(
            JsonNode left, JsonNode right, boolean allowCost) {
        Map<String, IndexedLine> before = indexLinesByDisambiguatedKey(left);
        Map<String, IndexedLine> after = indexLinesByDisambiguatedKey(right);
        Set<String> keys = new LinkedHashSet<>(before.keySet());
        keys.addAll(after.keySet());
        List<DisambiguatedLineDiff> diffs = new ArrayList<>();
        for (String key : keys) {
            IndexedLine l = before.get(key);
            IndexedLine r = after.get(key);
            JsonNode leftNode = l == null ? null : l.node();
            JsonNode rightNode = r == null ? null : r.node();
            if (!exactlyEqual(leftNode, rightNode)) {
                IndexedLine meta = l != null ? l : r;
                diffs.add(new DisambiguatedLineDiff(
                        meta.index(),
                        key,
                        meta.sku(),
                        meta.discriminator(),
                        PricingAuditViews.redactJsonNode(leftNode, allowCost),
                        PricingAuditViews.redactJsonNode(rightNode, allowCost)));
            }
        }
        return List.copyOf(diffs);
    }

    private static Map<String, IndexedLine> indexLinesByDisambiguatedKey(JsonNode resultTree) {
        Map<String, IndexedLine> map = new LinkedHashMap<>();
        if (resultTree == null || !resultTree.isObject()) {
            return map;
        }
        JsonNode lines = resultTree.get("lineResults");
        if (lines == null || !lines.isArray()) {
            return map;
        }
        for (int i = 0; i < lines.size(); i++) {
            JsonNode line = lines.get(i);
            String sku = textOrNull(line, "productExternalId");
            String discriminator = extractLineDiscriminator(line);
            String key = formatLineKey(i, sku, discriminator);
            map.put(key, new IndexedLine(i, sku, discriminator, line));
        }
        return map;
    }

    /**
     * Builds an unambiguous key for a priced line so multiple lines sharing the exact same SKU
     * ({@code productExternalId}) never collide during replay or waterfall explain (T23).
     */
    static String lineKey(int lineIndex, PricingLineResult line) {
        String sku = line == null ? null : line.getProductExternalId();
        String discriminator = extractLineDiscriminator(line);
        return formatLineKey(lineIndex, sku, discriminator);
    }

    static String extractLineDiscriminator(PricingLineResult line) {
        if (line == null) {
            return null;
        }
        if (line.getPool() != null && line.getPool().lineId() != null && !line.getPool().lineId().isBlank()) {
            return line.getPool().lineId();
        }
        Map<String, Object> metadata = line.getMetadata();
        if (metadata != null) {
            for (String key : List.of("lineId", "quoteLineId", "externalLineId", "lineKey")) {
                Object val = metadata.get(key);
                if (val != null && !val.toString().isBlank()) {
                    return val.toString();
                }
            }
        }
        return null;
    }

    private static String extractLineDiscriminator(JsonNode line) {
        if (line == null || !line.isObject()) {
            return null;
        }
        JsonNode pool = line.get("pool");
        if (pool != null && pool.isObject()) {
            String poolLineId = textOrNull(pool, "lineId");
            if (poolLineId != null) {
                return poolLineId;
            }
        }
        JsonNode metadata = line.get("metadata");
        if (metadata != null && metadata.isObject()) {
            for (String key : List.of("lineId", "quoteLineId", "externalLineId", "lineKey")) {
                String value = textOrNull(metadata, key);
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String formatLineKey(int index, String sku, String discriminator) {
        String safeSku = (sku == null || sku.isBlank()) ? "UNKNOWN_SKU" : sku;
        return discriminator == null || discriminator.isBlank()
                ? index + ":" + safeSku
                : index + ":" + safeSku + "#" + discriminator;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String text = node.get(field).asText();
        return text == null || text.isBlank() ? null : text;
    }

    private static JsonNode toExactTree(ObjectMapper objectMapper, PricingResult result) {
        try {
            return CalculationTraceCodec.exactTreeReader(objectMapper)
                    .readTree(objectMapper.writeValueAsString(result));
        } catch (JsonProcessingException e) {
            throw new BusinessException("Replayed calculation could not be compared", "TRACE_REPLAY_FAILED");
        }
    }

    private static Comparison compareTrees(JsonNode recorded, JsonNode replayedTree) {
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

    public enum ReplayMode {
        STORED_EVIDENCE,
        PINNED_VERSION_REEVALUATION,
        CURRENT_CATALOG_COMPARISON
    }

    public record DisambiguatedLineDiff(
            int lineIndex,
            String lineKey,
            String productExternalId,
            String lineDiscriminator,
            JsonNode recorded,
            JsonNode replayed) {
    }

    public record ModeReplayResult(
            Long auditId,
            String auditUuid,
            ReplayMode mode,
            CalculationReplayResult.Outcome outcome,
            String comparisonRevisionId,
            boolean mutatedRecordedAudit,
            boolean sha256Verified,
            String configHash,
            String priceBookVersion,
            String procedureVersion,
            String comparedProcedureVersion,
            int elementsCompared,
            List<CalculationReplayResult.ElementDifference> differences,
            List<String> disambiguatedLineKeys,
            List<DisambiguatedLineDiff> disambiguatedLineDifferences,
            boolean costRedacted) {
    }

    private record DecodedReplayableTrace(CalculationTrace trace, JsonNode recordedResult) {
    }

    private record IndexedLine(int index, String sku, String discriminator, JsonNode node) {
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
