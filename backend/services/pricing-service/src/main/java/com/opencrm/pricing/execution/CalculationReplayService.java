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
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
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
 * ReplayCalculation(auditId) (DRG-311 AC2) and three-mode reproducible explanation replay (DRG-440 / DRG-1023 A10/T23).
 *
 * <p>Role visibility is derived solely from the trusted security context ({@link PricingAuditViews#isAdminCaller()}).
 * Before comparing elements or lines, both JSON trees are role-filtered so a cost-only change produces ZERO
 * Sales-visible diff rows or trace presence for non-{@code Admin} callers.
 *
 * <p>Read-only: replay and comparison never mutate or write a {@link PricingAuditLog} row.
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
        DecodedReplayableTrace decoded = tryDecodeHistoricalTrace(audit);
        if (decoded == null) {
            throw new BusinessException("Pricing audit " + auditId + " has no replayable calculation trace",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }

        CalculationTrace trace = decoded.trace();
        PricingExecutionService.ReplayedCalculation replayed = pricingExecutionService.replay(trace);
        Comparison comparison = compare(objectMapper, decoded.recordedResult(), replayed.result());
        return new CalculationReplayResult(audit.getId(), audit.getUuid(),
                comparison.differences().isEmpty() ? CalculationReplayResult.Outcome.MATCH
                        : CalculationReplayResult.Outcome.MISMATCH,
                trace.configHash(), trace.priceBookVersion(), trace.procedureVersion(), replayed.procedureVersion(),
                comparison.elementsCompared(), comparison.differences());
    }

    /**
     * Explicit A10 / T23 three-mode replay deriving role visibility solely from the trusted security context
     * ({@link PricingAuditViews#isAdminCaller()}):
     * <ul>
     *   <li>{@link ReplayMode#STORED_EVIDENCE}: reads and verifies recorded evidence with zero execution; returns
     *       {@link ReplayOutcome#INCOMPLETE_EVIDENCE} when trace/digest evidence is absent or overflowed.</li>
     *   <li>{@link ReplayMode#PINNED_VERSION_REEVALUATION}: re-evaluates at pinned clock, pricebook, and contracted
     *       prices, comparing role-filtered trees so cost-only diffs never appear to non-Admin callers.</li>
     *   <li>{@link ReplayMode#CURRENT_CATALOG_COMPARISON}: deep-copies recorded context, applies optional changed
     *       commercial terms ({@link ComparisonTermsOverride}), simulates against current catalog/pricebook/rules on
     *       a separate comparison revision without mutating the recorded audit entry, and compares role-filtered
     *       trees with identical-SKU line disambiguation.</li>
     * </ul>
     */
    public ModeReplayResult replay(Long auditId, ReplayMode mode) {
        return replay(auditId, mode, null);
    }

    public ModeReplayResult replay(Long auditId, ReplayMode mode, ComparisonTermsOverride termsOverride) {
        Objects.requireNonNull(mode, "mode");
        boolean isAdmin = PricingAuditViews.isAdminCaller();
        PricingAuditLog audit = auditLogRepository.findById(auditId)
                .orElseThrow(() -> new ResourceNotFoundException("Pricing audit", auditId));
        return switch (mode) {
            case STORED_EVIDENCE -> replayStoredEvidence(audit, isAdmin);
            case PINNED_VERSION_REEVALUATION -> replayPinnedVersion(audit, isAdmin);
            case CURRENT_CATALOG_COMPARISON -> replayCurrentCatalogComparison(audit, termsOverride, isAdmin);
        };
    }

    /**
     * Compares two persisted audit revisions without executing pricing or mutating either audit record. Compares
     * role-filtered trees derived solely from the trusted security context so cost-only changes produce ZERO
     * Sales-visible diff rows.
     */
    public ModeReplayResult compareAuditRevisions(Long baseAuditId, Long comparisonAuditId) {
        boolean isAdmin = PricingAuditViews.isAdminCaller();
        PricingAuditLog base = auditLogRepository.findById(baseAuditId)
                .orElseThrow(() -> new ResourceNotFoundException("Pricing audit", baseAuditId));
        PricingAuditLog compared = auditLogRepository.findById(comparisonAuditId)
                .orElseThrow(() -> new ResourceNotFoundException("Pricing audit", comparisonAuditId));

        if (base.getQuoteExternalId() == null || base.getQuoteExternalId().isBlank()
                || !Objects.equals(base.getQuoteExternalId(), compared.getQuoteExternalId())
                || (base.getCustomerExternalId() != null && compared.getCustomerExternalId() != null
                        && !Objects.equals(base.getCustomerExternalId(), compared.getCustomerExternalId()))) {
            throw new BusinessException("Cannot compare revisions belonging to unrelated quotes",
                    HttpStatus.UNPROCESSABLE_CONTENT, "UNRELATED_AUDIT_REVISIONS");
        }

        verifyCapturedShaOrThrow(base);
        verifyCapturedShaOrThrow(compared);

        JsonNode leftRaw = tryStoredResultTree(base);
        JsonNode rightRaw = tryStoredResultTree(compared);
        if (leftRaw == null || rightRaw == null) {
            List<String> missing = new ArrayList<>();
            if (leftRaw == null) {
                missing.add("BASE_STORED_RESULT_MISSING");
            }
            if (rightRaw == null) {
                missing.add("COMPARISON_STORED_RESULT_MISSING");
            }
            return incompleteResult(base, ReplayMode.CURRENT_CATALOG_COMPARISON, null, missing, isAdmin);
        }

        JsonNode leftComparable = PricingAuditViews.redactJsonNodeInternal(leftRaw, isAdmin);
        JsonNode rightComparable = PricingAuditViews.redactJsonNodeInternal(rightRaw, isAdmin);
        Comparison comparison = compareTrees(leftComparable, rightComparable);
        List<String> lineKeys = collectDisambiguatedLineKeys(leftComparable, rightComparable);
        List<DisambiguatedLineDiff> lineDiffs = compareDisambiguatedLines(leftComparable, rightComparable);

        return new ModeReplayResult(
                base.getId(),
                base.getUuid(),
                ReplayMode.CURRENT_CATALOG_COMPARISON,
                comparison.differences().isEmpty() ? ReplayOutcome.MATCH : ReplayOutcome.MISMATCH,
                1,
                2,
                "rev-compare-" + base.getId() + "-vs-" + compared.getId(),
                false,
                verifyStoredSha256(base) && verifyStoredSha256(compared),
                base.getTraceSha256(),
                base.getConfigHash(),
                base.getPriceBookVersion(),
                base.getProcedureVersion(),
                compared.getProcedureVersion(),
                comparison.elementsCompared(),
                comparison.differences(),
                lineKeys,
                lineDiffs,
                List.of(),
                leftComparable,
                !isAdmin);
    }

    private ModeReplayResult replayStoredEvidence(PricingAuditLog audit, boolean isAdmin) {
        List<String> missing = new ArrayList<>();
        if (audit.getTraceStatus() != null && audit.getTraceStatus() != TraceStatus.CAPTURED) {
            missing.add("CALCULATION_TRACE_STATUS_" + audit.getTraceStatus().name());
        } else if (audit.getCalculationTrace() == null || audit.getTraceStatus() == null) {
            missing.add("CALCULATION_TRACE_BODY");
        }
        if (audit.getTraceSha256() == null || audit.getTraceSha256().isBlank()) {
            missing.add("TRACE_SHA256_DIGEST");
        }

        JsonNode storedRaw = tryStoredResultTree(audit);
        if (storedRaw == null) {
            missing.add("STORED_RESULT_SNAPSHOT");
            return incompleteResult(audit, ReplayMode.STORED_EVIDENCE, null, missing, isAdmin);
        }

        boolean shaVerified = verifyStoredSha256(audit);
        if (missing.isEmpty() && !shaVerified) {
            throw new BusinessException("Stored calculation trace integrity check failed",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_INTEGRITY_MISMATCH");
        }

        JsonNode visibleStored = PricingAuditViews.redactJsonNodeInternal(storedRaw, isAdmin);
        Map<String, JsonNode> storedElements = elements(visibleStored);
        List<String> lineKeys = collectDisambiguatedLineKeys(visibleStored, visibleStored);

        ReplayOutcome outcome = missing.isEmpty() ? ReplayOutcome.MATCH : ReplayOutcome.INCOMPLETE_EVIDENCE;
        return new ModeReplayResult(
                audit.getId(),
                audit.getUuid(),
                ReplayMode.STORED_EVIDENCE,
                outcome,
                1,
                null,
                null,
                false,
                shaVerified,
                audit.getTraceSha256(),
                audit.getConfigHash(),
                audit.getPriceBookVersion(),
                audit.getProcedureVersion(),
                audit.getProcedureVersion(),
                storedElements.size(),
                List.of(),
                lineKeys,
                List.of(),
                List.copyOf(missing),
                visibleStored,
                !isAdmin);
    }

    private ModeReplayResult replayPinnedVersion(PricingAuditLog audit, boolean isAdmin) {
        DecodedReplayableTrace decoded = tryDecodeHistoricalTrace(audit);
        if (decoded == null) {
            List<String> missing = missingTraceReasons(audit);
            return incompleteResult(audit, ReplayMode.PINNED_VERSION_REEVALUATION,
                    tryStoredResultTree(audit), missing, isAdmin);
        }

        PricingExecutionService.ReplayedCalculation replayed = pricingExecutionService.replay(decoded.trace());
        JsonNode replayedRaw = toExactTree(objectMapper, replayed.result());

        // Compare ROLE-FILTERED trees so cost-only changes produce ZERO Sales-visible diff rows (Blocker 4).
        JsonNode leftComparable = PricingAuditViews.redactJsonNodeInternal(decoded.recordedResult(), isAdmin);
        JsonNode rightComparable = PricingAuditViews.redactJsonNodeInternal(replayedRaw, isAdmin);

        Comparison comparison = compareTrees(leftComparable, rightComparable);
        List<String> lineKeys = collectDisambiguatedLineKeys(leftComparable, rightComparable);
        List<DisambiguatedLineDiff> lineDiffs = compareDisambiguatedLines(leftComparable, rightComparable);

        List<String> missingInputs = new ArrayList<>();
        boolean procedureDrifted = !Objects.equals(decoded.trace().procedureVersion(), replayed.procedureVersion());
        if (procedureDrifted) {
            missingInputs.add("PINNED_RULE_ARTIFACT_SNAPSHOT_DRIFT");
        }

        // Procedure drift MUST NOT report MATCH even when calculated prices happen to remain unchanged.
        ReplayOutcome outcome = procedureDrifted
                ? ReplayOutcome.INCOMPLETE_EVIDENCE
                : (comparison.differences().isEmpty() ? ReplayOutcome.MATCH : ReplayOutcome.MISMATCH);

        return new ModeReplayResult(
                audit.getId(),
                audit.getUuid(),
                ReplayMode.PINNED_VERSION_REEVALUATION,
                outcome,
                1,
                null,
                null,
                false,
                verifyStoredSha256(audit),
                audit.getTraceSha256(),
                decoded.trace().configHash(),
                decoded.trace().priceBookVersion(),
                decoded.trace().procedureVersion(),
                replayed.procedureVersion(),
                comparison.elementsCompared(),
                comparison.differences(),
                lineKeys,
                lineDiffs,
                List.copyOf(missingInputs),
                leftComparable,
                !isAdmin);
    }

    private ModeReplayResult replayCurrentCatalogComparison(
            PricingAuditLog audit, ComparisonTermsOverride termsOverride, boolean isAdmin) {
        // Verify stored SHA-256 BEFORE executing simulation so tampered traces never execute.
        verifyCapturedShaOrThrow(audit);
        DecodedReplayableTrace decoded = tryDecodeReplayableTrace(audit);
        if (decoded == null) {
            return incompleteResult(audit, ReplayMode.CURRENT_CATALOG_COMPARISON,
                    tryStoredResultTree(audit), missingTraceReasons(audit), isAdmin);
        }

        PricingContext isolatedContext = objectMapper.convertValue(decoded.trace().context(), PricingContext.class);
        applyTermsOverride(isolatedContext, termsOverride);
        PricingResult simulated = pricingExecutionService.simulate(isolatedContext);
        JsonNode comparedRaw = toExactTree(objectMapper, simulated);

        // Compare ROLE-FILTERED trees so cost-only changes produce ZERO Sales-visible diff rows (Blocker 4).
        JsonNode leftComparable = PricingAuditViews.redactJsonNodeInternal(decoded.recordedResult(), isAdmin);
        JsonNode rightComparable = PricingAuditViews.redactJsonNodeInternal(comparedRaw, isAdmin);

        Comparison comparison = compareTrees(leftComparable, rightComparable);
        List<String> lineKeys = collectDisambiguatedLineKeys(leftComparable, rightComparable);
        List<DisambiguatedLineDiff> lineDiffs = compareDisambiguatedLines(leftComparable, rightComparable);

        int baseRevision = termsOverride != null && termsOverride.baseRevisionNumber() != null
                && termsOverride.baseRevisionNumber() > 0 ? termsOverride.baseRevisionNumber() : 1;
        int comparisonRevision = baseRevision + 1;

        return new ModeReplayResult(
                audit.getId(),
                audit.getUuid(),
                ReplayMode.CURRENT_CATALOG_COMPARISON,
                comparison.differences().isEmpty() ? ReplayOutcome.MATCH : ReplayOutcome.MISMATCH,
                baseRevision,
                comparisonRevision,
                "cmp-" + audit.getId() + "-rev-" + comparisonRevision + "-" + UUID.randomUUID(),
                false,
                verifyStoredSha256(audit),
                audit.getTraceSha256(),
                decoded.trace().configHash(),
                decoded.trace().priceBookVersion(),
                decoded.trace().procedureVersion(),
                termsOverride == null ? "current-catalog-simulation" : "current-catalog-changed-terms-simulation",
                comparison.elementsCompared(),
                comparison.differences(),
                lineKeys,
                lineDiffs,
                List.of(),
                leftComparable,
                !isAdmin);
    }

    private static void applyTermsOverride(PricingContext context, ComparisonTermsOverride override) {
        if (context == null || override == null) {
            return;
        }
        if (override.pricingDate() != null) {
            context.setPricingDate(override.pricingDate());
        }
        if (override.durationInMonths() != null && override.durationInMonths() > 0) {
            context.setDurationInMonths(override.durationInMonths());
        }
        if (override.region() != null && !override.region().isBlank()) {
            context.setRegion(override.region());
        }
        if (override.currency() != null && !override.currency().isBlank()) {
            context.setCurrency(override.currency());
        }
        if (override.lineOverrides() != null && context.getLineItems() != null) {
            List<PricingLineRequest> lines = context.getLineItems();
            for (LineTermOverride lineOverride : override.lineOverrides()) {
                if (lineOverride != null
                        && lineOverride.lineIndex() >= 0
                        && lineOverride.lineIndex() < lines.size()
                        && lineOverride.quantity() != null
                        && lineOverride.quantity() > 0) {
                    lines.get(lineOverride.lineIndex()).setQuantity(lineOverride.quantity());
                }
            }
        }
    }

    private ModeReplayResult incompleteResult(
            PricingAuditLog audit,
            ReplayMode mode,
            JsonNode rawStoredFallback,
            List<String> missingInputs,
            boolean isAdmin) {
        JsonNode visibleFallback = PricingAuditViews.redactJsonNodeInternal(rawStoredFallback, isAdmin);
        List<String> lineKeys = visibleFallback == null
                ? List.of() : collectDisambiguatedLineKeys(visibleFallback, visibleFallback);
        return new ModeReplayResult(
                audit.getId(),
                audit.getUuid(),
                mode,
                ReplayOutcome.INCOMPLETE_EVIDENCE,
                1,
                null,
                null,
                false,
                false,
                audit.getTraceSha256(),
                audit.getConfigHash(),
                audit.getPriceBookVersion(),
                audit.getProcedureVersion(),
                null,
                visibleFallback == null ? 0 : elements(visibleFallback).size(),
                List.of(),
                lineKeys,
                List.of(),
                List.copyOf(missingInputs),
                visibleFallback,
                !isAdmin);
    }

    private DecodedReplayableTrace tryDecodeHistoricalTrace(PricingAuditLog audit) {
        if (audit.getCalculationTrace() == null || audit.getTraceStatus() != TraceStatus.CAPTURED) {
            return null;
        }
        verifyCapturedShaOrThrow(audit);
        CalculationTraceCodec codec = new CalculationTraceCodec(objectMapper);
        JsonNode body = codec.decodeTree(audit.getCalculationTrace());
        if (body == null || !body.isObject()) {
            throw new BusinessException("Recorded calculation trace is unreadable",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_UNREADABLE");
        }
        if (!body.hasNonNull("context") || !body.hasNonNull("result") || !body.hasNonNull("pricedAt")) {
            return null;
        }
        // Check the JSON token before Jackson can coerce it to int. Typed replay checks supported versions.
        JsonNode version = body.path("traceVersion");
        if (!version.isIntegralNumber() || !version.canConvertToInt()) {
            throw new BusinessException("Historical replay requires an integer calculation trace version",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }
        CalculationTrace trace = codec.decode(audit.getCalculationTrace());
        return trace.replayable() ? new DecodedReplayableTrace(trace, body.get("result")) : null;
    }

    private DecodedReplayableTrace tryDecodeReplayableTrace(PricingAuditLog audit) {
        if (audit.getCalculationTrace() == null || audit.getTraceStatus() != TraceStatus.CAPTURED) {
            return null;
        }
        CalculationTraceCodec codec = new CalculationTraceCodec(objectMapper);
        CalculationTrace trace = codec.decode(audit.getCalculationTrace());
        JsonNode recorded = codec.decodeTree(audit.getCalculationTrace()).get("result");
        if (!trace.replayable() || recorded == null || recorded.isNull()) {
            return null;
        }
        return new DecodedReplayableTrace(trace, recorded);
    }

    private static List<String> missingTraceReasons(PricingAuditLog audit) {
        List<String> reasons = new ArrayList<>();
        if (audit.getCalculationTrace() == null || audit.getTraceStatus() == null) {
            reasons.add("CALCULATION_TRACE_BODY");
        } else if (audit.getTraceStatus() != TraceStatus.CAPTURED) {
            reasons.add("CALCULATION_TRACE_STATUS_" + audit.getTraceStatus().name());
        } else {
            reasons.add("REPLAYABLE_TRACE_INPUTS");
        }
        if (audit.getTraceSha256() == null || audit.getTraceSha256().isBlank()) {
            reasons.add("TRACE_SHA256_DIGEST");
        }
        return reasons;
    }

    private JsonNode tryStoredResultTree(PricingAuditLog audit) {
        if (audit.getCalculationTrace() != null && audit.getTraceStatus() == TraceStatus.CAPTURED) {
            try {
                JsonNode traceResult = new CalculationTraceCodec(objectMapper)
                        .decodeTree(audit.getCalculationTrace()).get("result");
                if (traceResult != null && !traceResult.isNull()) {
                    return traceResult;
                }
            } catch (BusinessException ignored) {
                // Fall back to outputSnapshot below when trace payload cannot be decoded.
            }
        }
        if (audit.getOutputSnapshot() != null && !audit.getOutputSnapshot().isBlank()) {
            try {
                JsonNode tree = CalculationTraceCodec.exactTreeReader(objectMapper).readTree(audit.getOutputSnapshot());
                return tree != null && !tree.isNull() ? tree : null;
            } catch (JsonProcessingException ignored) {
                return null;
            }
        }
        return null;
    }

    private static void verifyCapturedShaOrThrow(PricingAuditLog audit) {
        if (audit.getTraceStatus() == TraceStatus.CAPTURED
                && audit.getCalculationTrace() != null
                && audit.getTraceSha256() != null
                && !audit.getTraceSha256().isBlank()
                && !verifyStoredSha256(audit)) {
            throw new BusinessException("Stored calculation trace integrity check failed",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_INTEGRITY_MISMATCH");
        }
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

    private static List<String> collectDisambiguatedLineKeys(JsonNode left, JsonNode right) {
        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(indexLinesByDisambiguatedKey(left).keySet());
        keys.addAll(indexLinesByDisambiguatedKey(right).keySet());
        return List.copyOf(keys);
    }

    /**
     * Compares ALREADY role-filtered trees line by line using unambiguous identical-SKU line keys.
     * Because trees are role-filtered before comparison, cost-only changes produce ZERO diffs for non-Admin callers.
     */
    private static List<DisambiguatedLineDiff> compareDisambiguatedLines(JsonNode leftTree, JsonNode rightTree) {
        Map<String, IndexedLine> before = indexLinesByDisambiguatedKey(leftTree);
        Map<String, IndexedLine> after = indexLinesByDisambiguatedKey(rightTree);
        String oldApproval = approvalSummary(leftTree);
        String newApproval = approvalSummary(rightTree);
        String approvalImpact = Objects.equals(oldApproval, newApproval)
                ? "UNCHANGED"
                : oldApproval + " -> " + newApproval;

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
                        decimalOrNull(leftNode, "finalPrice"),
                        decimalOrNull(rightNode, "finalPrice"),
                        extractGoverningRule(rightNode != null ? rightNode : leftNode),
                        approvalImpact,
                        leftNode,
                        rightNode));
            }
        }
        return List.copyOf(diffs);
    }

    private static String approvalSummary(JsonNode resultTree) {
        if (resultTree == null || !resultTree.isObject()) {
            return "NONE";
        }
        String state = textOrNull(resultTree, "approvalState");
        String tier = textOrNull(resultTree, "approvalTier");
        if (state == null && tier == null) {
            return "NONE";
        }
        return tier == null ? state : state + ":" + tier;
    }

    private static String extractGoverningRule(JsonNode lineNode) {
        if (lineNode == null || !lineNode.isObject()) {
            return null;
        }
        JsonNode metadata = lineNode.get("metadata");
        if (metadata != null && metadata.isObject()) {
            String policyRule = textOrNull(metadata, "policyRule");
            if (policyRule != null) {
                return policyRule;
            }
            String governingRule = textOrNull(metadata, "governingRule");
            if (governingRule != null) {
                return governingRule;
            }
        }
        JsonNode codes = lineNode.get("explanationCodes");
        if (codes != null && codes.isArray() && !codes.isEmpty() && codes.get(0).isTextual()) {
            return codes.get(0).asText();
        }
        return null;
    }

    private static BigDecimal decimalOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull() || !node.get(field).isNumber()) {
            return null;
        }
        return node.get(field).decimalValue();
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

    /** The outcome of comparing a recorded result tree with a replayed result. */
    record Comparison(int elementsCompared, List<CalculationReplayResult.ElementDifference> differences) {
    }

    /** Compares the recorded result tree with the replayed result, element by element, with exact decimals. */
    static Comparison compare(ObjectMapper objectMapper, JsonNode recorded, PricingResult replayed) {
        JsonNode replayedTree = toExactTree(objectMapper, replayed);
        return compareTrees(recorded, replayedTree);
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

    public enum ReplayMode {
        STORED_EVIDENCE,
        PINNED_VERSION_REEVALUATION,
        CURRENT_CATALOG_COMPARISON
    }

    public enum ReplayOutcome {
        MATCH,
        MISMATCH,
        INCOMPLETE_EVIDENCE
    }

    public record LineTermOverride(int lineIndex, Integer quantity) {
    }

    /** Changed commercial terms applied ONLY in Mode 3 ({@link ReplayMode#CURRENT_CATALOG_COMPARISON}) on a separate revision. */
    public record ComparisonTermsOverride(
            Integer baseRevisionNumber,
            LocalDate pricingDate,
            Integer durationInMonths,
            String region,
            String currency,
            List<LineTermOverride> lineOverrides) {
        public ComparisonTermsOverride {
            lineOverrides = lineOverrides == null ? List.of() : List.copyOf(lineOverrides);
        }
    }

    public record DisambiguatedLineDiff(
            int lineIndex,
            String lineKey,
            String productExternalId,
            String lineDiscriminator,
            BigDecimal oldNet,
            BigDecimal newNet,
            String governingRule,
            String approvalImpact,
            JsonNode recorded,
            JsonNode replayed) {
    }

    public record ModeReplayResult(
            Long auditId,
            String auditUuid,
            ReplayMode mode,
            ReplayOutcome outcome,
            int baseRevisionNumber,
            Integer comparisonRevisionNumber,
            String comparisonRevisionId,
            boolean mutatedRecordedAudit,
            boolean sha256Verified,
            String recordedTraceSha256,
            String configHash,
            String priceBookVersion,
            String procedureVersion,
            String comparedProcedureVersion,
            int elementsCompared,
            List<CalculationReplayResult.ElementDifference> differences,
            List<String> disambiguatedLineKeys,
            List<DisambiguatedLineDiff> disambiguatedLineDifferences,
            List<String> missingHistoricalInputs,
            JsonNode storedResult,
            boolean costRedacted) {
    }

    private record DecodedReplayableTrace(CalculationTrace trace, JsonNode recordedResult) {
    }

    private record IndexedLine(int index, String sku, String discriminator, JsonNode node) {
    }
}
