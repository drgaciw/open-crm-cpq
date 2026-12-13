package com.opencrm.approval.inbox;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DRG-1074 (BC-04-08, Decision N6.1..N6.3) domain models for the evidence-based decision inbox.
 *
 * <p>Strictly separates {@link BusinessRuleResultView} from {@link ModelAdviceView}, maps model
 * {@code actionId} values to approved static labels without synthesizing rationale text, and never
 * embeds restricted citation metadata in viewer responses.</p>
 */
public final class DecisionInboxModels {

    private DecisionInboxModels() {
    }

    public enum DecisionInboxAction {
        REQUEST_EVIDENCE,
        ACKNOWLEDGE,
        DISMISS,
        PROPOSE_DRAFT
    }

    public enum DecisionCardStatus {
        OPEN,
        STALE,
        ACTIONED,
        DISMISSED,
        EXPIRED
    }

    public enum DismissalQualityReason {
        IRRELEVANT_ADVICE,
        MISSING_CONTEXT,
        STALE_DATA,
        CONFLICTS_WITH_CUSTOMER_AGREEMENT,
        INACCURATE_ACTION
    }

    /** N6.3: static approved action labels; application NEVER synthesizes model rationale text. */
    public static final Map<String, String> APPROVED_ACTION_LABELS = Map.of(
            "PROPOSE_DRAFT", "Propose Draft Revision",
            "REQUEST_EVIDENCE", "Request Supporting Evidence",
            "ACKNOWLEDGE", "Acknowledge Advisory Signal",
            "DISMISS", "Dismiss Advisory Card",
            "APPROVE", "Route to Approver for Binding Approval",
            "REJECT", "Route to Approver for Binding Rejection",
            "ESCALATE", "Route to Next Approval Tier"
    );

    public static String approvedLabelFor(String actionId) {
        if (actionId == null || actionId.isBlank()) {
            return "Review Required";
        }
        return APPROVED_ACTION_LABELS.getOrDefault(actionId.trim().toUpperCase(java.util.Locale.ROOT), "Review Required");
    }

    public record EvidenceCitation(
            String citationId,
            String title,
            String documentRef,
            String requiredAuthority,
            String excerpt,
            String url) {
    }

    public record AuthorizedCitationView(
            String citationId,
            String title,
            String documentRef,
            String excerpt,
            String url) {
    }

    public record RevisionDiffEntry(
            String field,
            String previousValue,
            String currentValue) {
    }

    public record BusinessRuleResultView(
            String verdict,
            String requiredTier,
            List<String> reasonCodes) {
    }

    /**
     * N6.3: Action-ID-only model advice view. Deliberately omits any free-text rationale field and
     * keeps {@code autoInvoked = false}.
     */
    public record ModelAdviceView(
            String recommendedActionId,
            String approvedActionLabel,
            BigDecimal confidence,
            String modelId,
            String advisoryEvaluationId,
            boolean autoInvoked) {
    }

    public record DecisionReviewCardView(
            UUID cardId,
            String tenantId,
            String subjectType,
            String subjectId,
            int subjectRevision,
            String decisionQuestion,
            BusinessRuleResultView businessRuleResult,
            ModelAdviceView modelAdvice,
            List<DecisionInboxAction> permittedActions,
            List<AuthorizedCitationView> authorizedEvidence,
            int redactedEvidenceCount,
            List<String> missingInformation,
            List<String> alternatives,
            List<RevisionDiffEntry> revisionDiff,
            DecisionCardStatus status,
            Instant expiresAt,
            Instant createdAt) {
    }

    public record PublishDecisionCardRequest(
            String tenantId,
            String subjectType,
            String subjectId,
            int subjectRevision,
            String decisionQuestion,
            String businessRuleVerdict,
            String businessRuleTier,
            List<String> businessRuleReasonCodes,
            String modelRecommendedActionId,
            BigDecimal modelConfidence,
            String modelId,
            String advisoryEvaluationId,
            List<EvidenceCitation> evidenceCitations,
            List<String> missingInformation,
            List<String> alternatives,
            List<RevisionDiffEntry> revisionDiff,
            Instant expiresAt) {
    }

    public record SubmitDecisionInboxActionRequest(
            String action,
            int expectedSubjectRevision,
            String idempotencyKey,
            String dismissalReasonCode,
            String comment) {
    }

    public record DecisionInboxActionResponse(
            UUID dispositionId,
            UUID cardId,
            int subjectRevision,
            DecisionInboxAction action,
            String routedOwningService,
            boolean commercialMutationCreated,
            boolean approvalCreated,
            boolean externalCommunicationSent,
            boolean duplicateReplay,
            UUID telemetryId,
            String dismissalReasonCode,
            Instant recordedAt) {
    }

    public record StaleRevisionConflictView(
            UUID cardId,
            int expectedSubjectRevision,
            int currentSubjectRevision,
            List<RevisionDiffEntry> revisionDiff,
            String message) {
    }
}
