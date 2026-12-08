package com.opencrm.contract.precedence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * DRG-599 CAM contested-mapping hold gate evaluator (OQ-599-9..11).
 *
 * <p>Stateless and side-effect free: NEVER mutates an {@link AmendmentDocument} or its executed commercial
 * envelope. Throws HTTP 409 {@code MAPPING_CONTESTED} fail-closed whenever a mapping-bearing line references
 * a {@code CONTESTED} / {@code MAPPING_HOLD} / non-apply-allowed product-service transition result.
 * Same-SKU {@code UPDATE} and {@code ADD} without a source SKU require no mapping and pass cleanly.
 */
@Component
public class MappingContestedHoldEvaluator {

    public static final String MAPPING_CONTESTED = "MAPPING_CONTESTED";
    public static final String HOLD_MAPPING = "MAPPING_HOLD";
    public static final String HOLD_NONE = "NONE";

    private static final Set<AmendmentDocumentStatus> TERMINAL_ENVELOPE_STATUSES = EnumSet.of(
            AmendmentDocumentStatus.EXECUTED,
            AmendmentDocumentStatus.APPLIED,
            AmendmentDocumentStatus.PARTIALLY_APPLIED
    );

    public enum MappingLineAction {
        ADD,
        UPDATE,
        REMOVE,
        UPGRADE,
        DOWNGRADE,
        SWAP,
        CONVERT,
        RENEW
    }

    public record TransitionCheckResult(
            boolean allowed,
            Integer relationshipVersion,
            String disputeStatus,
            String holdState,
            boolean applyAllowed,
            String refusalReason
    ) {
    }

    public record LineMappingEvaluationInput(
            MappingLineAction action,
            String sourceSku,
            String targetSku,
            Integer pinnedRelationshipVersion,
            TransitionCheckResult transitionResult
    ) {
    }

    public record HoldEvaluationOutcome(
            boolean mappingRequired,
            boolean held,
            boolean applyAllowed,
            String holdState,
            Integer resolvedRelationshipVersion,
            String reason
    ) {
    }

    /**
     * Evaluates a single line's product-service transition check against an amendment document without
     * mutating {@code document}. Throws HTTP 409 {@code MAPPING_CONTESTED} when a required mapping is held.
     */
    public HoldEvaluationOutcome evaluate(AmendmentDocument document, LineMappingEvaluationInput input) {
        if (document == null || document.getStatus() == null) {
            throw new BusinessException("AmendmentDocument with status is required",
                    HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        }
        return evaluate(document.getStatus(), input);
    }

    /**
     * Evaluates a line against an amendment document status (pure/stateless).
     */
    public HoldEvaluationOutcome evaluate(AmendmentDocumentStatus documentStatus, LineMappingEvaluationInput input) {
        if (documentStatus == null || input == null || input.action() == null) {
            throw new BusinessException("documentStatus and line evaluation input are required",
                    HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        }

        // First-slice same-SKU UPDATE/REMOVE and ADD without sourceSku require no SKU mapping (A3 / DRG-599)
        if (!requiresMapping(input)) {
            return new HoldEvaluationOutcome(
                    false,
                    false,
                    true,
                    HOLD_NONE,
                    null,
                    "NO_MAPPING_REQUIRED"
            );
        }

        TransitionCheckResult result = input.transitionResult();
        boolean contestedOrHeld = isContestedOrHeld(input.pinnedRelationshipVersion(), result);

        // Already applied envelopes are immutable and never mutated
        if (documentStatus == AmendmentDocumentStatus.APPLIED
                || documentStatus == AmendmentDocumentStatus.PARTIALLY_APPLIED) {
            return new HoldEvaluationOutcome(
                    true,
                    contestedOrHeld,
                    !contestedOrHeld,
                    contestedOrHeld ? HOLD_MAPPING : HOLD_NONE,
                    result != null ? result.relationshipVersion() : input.pinnedRelationshipVersion(),
                    contestedOrHeld ? MAPPING_CONTESTED : "ALREADY_APPLIED_IMMUTABLE"
            );
        }

        // Open pre-execution documents AND EXECUTED pre-apply gate fail closed with 409 MAPPING_CONTESTED
        // without mutating the document or executed commercial envelope (OQ-599-9..11)
        if (contestedOrHeld) {
            throw new BusinessException(
                    "Amendment is blocked by contested SKU mapping hold (" + MAPPING_CONTESTED + ")",
                    HttpStatus.CONFLICT,
                    MAPPING_CONTESTED);
        }

        return new HoldEvaluationOutcome(
                true,
                false,
                true,
                HOLD_NONE,
                result.relationshipVersion(),
                isTerminalEnvelope(documentStatus) ? "EXECUTED_PIN_VERIFIED" : "MAPPING_CLEARED"
        );
    }

    public boolean isTerminalEnvelope(AmendmentDocumentStatus status) {
        return status != null && TERMINAL_ENVELOPE_STATUSES.contains(status);
    }

    private static boolean requiresMapping(LineMappingEvaluationInput input) {
        String source = normalize(input.sourceSku());
        String target = normalize(input.targetSku());
        if (input.action() == MappingLineAction.ADD && source == null) {
            return false;
        }
        if (input.action() == MappingLineAction.REMOVE && target == null) {
            return false;
        }
        if ((input.action() == MappingLineAction.UPDATE
                || input.action() == MappingLineAction.REMOVE
                || input.action() == MappingLineAction.ADD)
                && source != null && source.equals(target)) {
            return false;
        }
        return true;
    }

    private static boolean isContestedOrHeld(Integer pinnedVersion, TransitionCheckResult result) {
        if (result == null) {
            return true;
        }
        if ("CONTESTED".equalsIgnoreCase(result.disputeStatus())) {
            return true;
        }
        if (HOLD_MAPPING.equalsIgnoreCase(result.holdState())) {
            return true;
        }
        if (!result.applyAllowed() || !result.allowed()) {
            return true;
        }
        // Pinned version clears ONLY when product-service resolves THAT pinned version as RESOLVED or ACTIVE
        if (pinnedVersion != null) {
            if (!pinnedVersion.equals(result.relationshipVersion())) {
                return true;
            }
            boolean resolvedOrActive = "RESOLVED".equalsIgnoreCase(result.disputeStatus())
                    || "ACTIVE".equalsIgnoreCase(result.disputeStatus());
            if (!resolvedOrActive) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
