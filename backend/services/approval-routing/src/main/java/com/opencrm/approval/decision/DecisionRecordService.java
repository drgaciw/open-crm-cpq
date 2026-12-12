package com.opencrm.approval.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalTimelineEntry;
import com.opencrm.approval.domain.ApprovalTimelineKind;
import com.opencrm.approval.domain.AuthorityComparisonSnapshot;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.ApprovalTimelineRepository;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.DecisionRecordedEvent;
import com.opencrm.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-310 / BC-20-02. RecordDecision: persists one {@link DecisionRecord} for an approval verdict and writes
 * {@code DecisionRecorded} to the outbox in the same transaction. This class is the contract's single emission
 * point (ADR-018 D9).
 *
 * <p>The source events carry who decided and when, but not the limits or the quote version, so both are read from
 * this schema: the thresholds from the routed {@link ApprovalRequest}, the quote version from the decision's
 * approval-history row (the version the decider acted on) or, failing that, the version the request was routed for.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class DecisionRecordService {

    static final String AGGREGATE_TYPE = "DecisionRecord";

    private final DecisionRecordRepository decisionRecordRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final ApprovalTimelineRepository timelineRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final ObjectMapper objectMapper;

    /** One approval decision as it arrived, with the envelope it arrived in. */
    public record ApprovalDecision(
            DecisionVerdict verdict,
            Long approvalRequestId,
            String quoteId,
            String approverId,
            String rationale,
            Instant decidedAt,
            String sourceEventType,
            String sourceEventId,
            String correlationId) {
    }

    /**
     * Records {@code decision} unless the same verdict on the same approval is already recorded.
     *
     * @return the record, or {@code null} when it was a duplicate
     * @throws NonRetryableEventException if this schema has no such approval request
     */
    public DecisionRecord recordApprovalDecision(ApprovalDecision decision) {
        if (decisionRecordRepository.existsByApprovalRequestIdAndVerdict(
                decision.approvalRequestId(), decision.verdict())) {
            log.info("Decision {} on approval {} is already recorded; skipping {}", decision.verdict(),
                    decision.approvalRequestId(), decision.sourceEventId());
            return null;
        }
        ApprovalRequest approval = approvalRequestRepository.findById(decision.approvalRequestId())
                .orElseThrow(() -> new NonRetryableEventException("Decision on unknown approval request "
                        + decision.approvalRequestId() + " for quote " + decision.quoteId()));

        DecisionRecordedEvent.Thresholds thresholds = thresholdsOf(approval);
        Instant recordedAt = Instant.now();
        DecisionRecord record = DecisionRecord.builder()
                .decisionType(DecisionType.APPROVAL)
                .verdict(decision.verdict())
                .quoteId(decision.quoteId())
                .quoteVersion(quoteVersionOf(approval, decision.verdict()))
                .tenantId(approval.getTenantId())
                .approvalRequestId(approval.getId())
                .approverId(decision.approverId())
                .rationale(decision.rationale())
                .thresholds(toJson(thresholds))
                .correlationId(decision.correlationId())
                .sourceEventType(decision.sourceEventType())
                .sourceEventId(decision.sourceEventId())
                .decidedAt(decision.decidedAt())
                .recordedAt(recordedAt)
                .build();
        record.setUuid(UUID.randomUUID().toString());
        record.setCreatedAt(recordedAt);
        DecisionRecord saved = persistAndPublish(record, thresholds);
        log.info("Recorded {} decision {} on approval {} for quote {} (correlation {})", saved.getVerdict(),
                saved.getDecisionId(), saved.getApprovalRequestId(), saved.getQuoteId(), saved.getCorrelationId());
        return saved;
    }

    /**
     * DRG-310 (A3.1..A3.4) / DRG-442..445 (A2.1..A2.3): additive command for recording an append-only
     * decision with strictly distinct evaluator/pricing/policy/authority IDs, separate advisory vs
     * binding route/disposition fields, canonical reuse digest, and release-identity quarantine.
     */
    public record SeparatedAuthorityDecisionCommand(
            ApprovalDecision decision,
            String advisoryEvaluationId,
            String pricingCalculationId,
            String policyVerdictId,
            String authorizedActionId,
            AuthorityComparisonSnapshot authoritySnapshot,
            DecisionReuseKey reuseKey,
            String capabilityProfileVersion,
            String requestedModelId,
            String returnedModelId,
            String approvedReleaseId,
            String observedReleaseId) {
    }

    /**
     * DRG-310 (A3.1..A3.4): records an approval decision while preserving distinct immutable IDs across
     * evaluator/advisory, pricing calculation, policy verdict, and authorized commercial action, and
     * quarantining any release-identity drift without altering the returned observed identity.
     */
    public DecisionRecord recordSeparatedAuthorityDecision(SeparatedAuthorityDecisionCommand command) {
        if (command == null || command.decision() == null) {
            throw new BusinessException("Decision command is required", HttpStatus.BAD_REQUEST, "INVALID_DECISION_COMMAND");
        }
        ApprovalDecision decision = command.decision();
        requireDistinctStageIds(
                command.advisoryEvaluationId(),
                command.pricingCalculationId(),
                command.policyVerdictId(),
                command.authorizedActionId());

        if (decisionRecordRepository.existsByApprovalRequestIdAndVerdict(
                decision.approvalRequestId(), decision.verdict())) {
            log.info("Decision {} on approval {} is already recorded; skipping {}", decision.verdict(),
                    decision.approvalRequestId(), decision.sourceEventId());
            return null;
        }
        ApprovalRequest approval = approvalRequestRepository.findById(decision.approvalRequestId())
                .orElseThrow(() -> new NonRetryableEventException("Decision on unknown approval request "
                        + decision.approvalRequestId() + " for quote " + decision.quoteId()));

        ReleaseIdentityVerification releaseCheck = ReleaseIdentityVerification.verify(
                command.capabilityProfileVersion(),
                command.requestedModelId(),
                command.returnedModelId(),
                command.approvedReleaseId(),
                command.observedReleaseId());

        String canonicalDigest = command.reuseKey() == null ? null : command.reuseKey().canonicalDigest();
        AuthorityComparisonSnapshot snapshot = command.authoritySnapshot();

        DecisionRecordedEvent.Thresholds thresholds = thresholdsOf(approval);
        Instant recordedAt = Instant.now();
        DecisionRecord record = DecisionRecord.builder()
                .decisionType(DecisionType.APPROVAL)
                .verdict(decision.verdict())
                .quoteId(decision.quoteId())
                .quoteVersion(quoteVersionOf(approval, decision.verdict()))
                .tenantId(approval.getTenantId())
                .approvalRequestId(approval.getId())
                .approverId(decision.approverId())
                .rationale(decision.rationale())
                .thresholds(toJson(thresholds))
                .correlationId(decision.correlationId())
                .sourceEventType(decision.sourceEventType())
                .sourceEventId(decision.sourceEventId())
                .decidedAt(decision.decidedAt())
                .recordedAt(recordedAt)
                .advisoryEvaluationId(trimToNull(command.advisoryEvaluationId()))
                .pricingCalculationId(trimToNull(command.pricingCalculationId()))
                .policyVerdictId(trimToNull(command.policyVerdictId()))
                .authorizedActionId(trimToNull(command.authorizedActionId()))
                .advisoryTier(snapshot == null ? null : snapshot.advisoryTier())
                .advisoryVocabulary(snapshot == null || snapshot.advisoryVocabulary() == null
                        ? null : snapshot.advisoryVocabulary().name())
                .minimumPolicyTier(snapshot == null || snapshot.minimumPolicyTier() == null
                        ? null : snapshot.minimumPolicyTier().name())
                .actualRouteTiers(snapshot == null ? null : trimToNull(snapshot.formattedActualRouteTiers()))
                .humanDisposition(snapshot == null ? decision.verdict().name() : snapshot.humanDisposition())
                .capabilityProfileVersion(releaseCheck.capabilityProfileVersion())
                .requestedModelId(releaseCheck.requestedModelId())
                .returnedModelId(releaseCheck.returnedModelId())
                .approvedReleaseId(releaseCheck.approvedReleaseId())
                .observedReleaseId(releaseCheck.observedReleaseId())
                .releaseQuarantined(releaseCheck.quarantined())
                .canonicalEvidenceDigest(canonicalDigest)
                .build();
        record.setUuid(UUID.randomUUID().toString());
        record.setCreatedAt(recordedAt);
        DecisionRecord saved = persistAndPublish(record, thresholds);
        if (saved.isReleaseQuarantined()) {
            log.warn("Quarantined decision {} for quote {} due to release identity drift (approved={}, observed={})",
                    saved.getDecisionId(), saved.getQuoteId(), saved.getApprovedReleaseId(), saved.getObservedReleaseId());
        }
        return saved;
    }

    /** Single ADR-018 D9 emission point for {@code DECISION_RECORDED_V1}. */
    private DecisionRecord persistAndPublish(DecisionRecord record, DecisionRecordedEvent.Thresholds thresholds) {
        DecisionRecord saved = decisionRecordRepository.save(record);
        DecisionRecordedEvent recorded = new DecisionRecordedEvent(
                saved.getDecisionId(),
                saved.getDecisionType().name(),
                saved.getVerdict().name(),
                saved.getQuoteId(),
                saved.getQuoteVersion(),
                saved.getTenantId(),
                saved.getApprovalRequestId(),
                saved.getApproverId(),
                saved.getRationale(),
                thresholds,
                saved.getCorrelationId(),
                saved.getSourceEventType(),
                saved.getSourceEventId(),
                saved.getDecidedAt(),
                saved.getRecordedAt());
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                saved.getQuoteId(),
                EventContractRegistry.DECISION_RECORDED_V1,
                recorded);
        return saved;
    }

    /**
     * DRG-310 (A3.1 / A3.4): strictly scoped decision reuse lookup.
     * Returns empty when any scope component is missing, when rubric/subject/tenant/version differs,
     * or when matching records are quarantined for release-identity drift.
     */
    @Transactional(readOnly = true)
    public Optional<DecisionRecordDto> findReusableDecision(DecisionReuseKey key) {
        if (key == null || !key.isComplete()) {
            return Optional.empty();
        }
        String tenantId = key.tenantId().trim();
        String digest = key.canonicalDigest();
        List<DecisionRecord> candidates = decisionRecordRepository
                .findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                        tenantId, digest);
        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        return candidates.stream()
                .filter(record -> record != null && !record.isReleaseQuarantined())
                .filter(record -> tenantId.equals(record.getTenantId()))
                .filter(record -> digest.equals(record.getCanonicalEvidenceDigest()))
                .filter(record -> key.subjectId().trim().equals(record.getQuoteId()))
                .filter(record -> key.quoteVersion().trim().equals(record.getQuoteVersion()))
                .findFirst()
                .map(DecisionRecordService::toDto);
    }

    /** Converts a {@link DecisionRecord} to its separated read DTO. */
    public static DecisionRecordDto toDto(DecisionRecord record) {
        if (record == null) {
            return null;
        }
        return DecisionRecordDto.builder()
                .decisionId(record.getDecisionId())
                .decisionType(record.getDecisionType())
                .verdict(record.getVerdict())
                .quoteId(record.getQuoteId())
                .quoteVersion(record.getQuoteVersion())
                .tenantId(record.getTenantId())
                .approvalRequestId(record.getApprovalRequestId())
                .approverId(record.getApproverId())
                .rationale(record.getRationale())
                .thresholds(record.getThresholds())
                .correlationId(record.getCorrelationId())
                .sourceEventType(record.getSourceEventType())
                .sourceEventId(record.getSourceEventId())
                .decidedAt(record.getDecidedAt())
                .recordedAt(record.getRecordedAt())
                .advisoryEvaluationId(record.getAdvisoryEvaluationId())
                .pricingCalculationId(record.getPricingCalculationId())
                .policyVerdictId(record.getPolicyVerdictId())
                .authorizedActionId(record.getAuthorizedActionId())
                .advisoryTier(record.getAdvisoryTier())
                .advisoryVocabulary(record.getAdvisoryVocabulary())
                .minimumPolicyTier(record.getMinimumPolicyTier())
                .actualRouteTiers(record.getActualRouteTiers())
                .humanDisposition(record.getHumanDisposition())
                .capabilityProfileVersion(record.getCapabilityProfileVersion())
                .requestedModelId(record.getRequestedModelId())
                .returnedModelId(record.getReturnedModelId())
                .approvedReleaseId(record.getApprovedReleaseId())
                .observedReleaseId(record.getObservedReleaseId())
                .releaseQuarantined(record.isReleaseQuarantined())
                .canonicalEvidenceDigest(record.getCanonicalEvidenceDigest())
                .build();
    }

    private static void requireDistinctStageIds(
            String advisoryEvaluationId,
            String pricingCalculationId,
            String policyVerdictId,
            String authorizedActionId) {
        Set<String> seen = new HashSet<>();
        for (String candidate : new String[]{
                advisoryEvaluationId, pricingCalculationId, policyVerdictId, authorizedActionId}) {
            String normalized = trimToNull(candidate);
            if (normalized != null && !seen.add(normalized)) {
                throw new BusinessException(
                        "Evaluator, pricing, policy verdict, and authorized action IDs must remain strictly distinct",
                        HttpStatus.BAD_REQUEST,
                        "DECISION_IDENTITY_CONFLATION");
            }
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static DecisionRecordedEvent.Thresholds thresholdsOf(ApprovalRequest approval) {
        return new DecisionRecordedEvent.Thresholds(
                approval.getApprovalTier(),
                approval.getApprovalType() == null ? null : approval.getApprovalType().name(),
                plain(approval.getRequestedDiscount()),
                plain(approval.getMarginDelta()),
                approval.getCurrencyCode(),
                approval.getBreachTypes(),
                approval.getMatrixId(),
                approval.getMatrixVersion(),
                approval.getRoutingStep(),
                approval.getPricingFingerprint(),
                approval.getGoverningPeriod());
    }

    /** The version on the newest history row for this verdict that has one, else the routed version. */
    private String quoteVersionOf(ApprovalRequest approval, DecisionVerdict verdict) {
        ApprovalTimelineKind kind = verdict == DecisionVerdict.GRANTED
                ? ApprovalTimelineKind.GRANTED : ApprovalTimelineKind.REJECTED;
        List<ApprovalTimelineEntry> rows = timelineRepository
                .findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(approval.getId());
        Long decided = null;
        if (rows != null) {
            for (ApprovalTimelineEntry row : rows) {
                if (row.getKind() == kind && row.getQuoteVersion() != null) {
                    decided = row.getQuoteVersion();
                }
            }
        }
        if (decided != null) {
            return decided.toString();
        }
        String routed = approval.getQuoteVersion();
        return routed == null || routed.isBlank() ? null : routed.strip();
    }

    private String toJson(DecisionRecordedEvent.Thresholds thresholds) {
        try {
            return objectMapper.writeValueAsString(thresholds);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize decision thresholds", e);
        }
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}
