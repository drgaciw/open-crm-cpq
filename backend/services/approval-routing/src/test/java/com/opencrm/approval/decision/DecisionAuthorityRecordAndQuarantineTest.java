package com.opencrm.approval.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.domain.AuthorityComparisonSnapshot;
import com.opencrm.approval.domain.DecisionTierComparator;
import com.opencrm.approval.domain.DecisionTierVocabulary;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.ApprovalTimelineRepository;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * DRG-310 (A3.1..A3.4): TDD proof of distinct evaluator vs authority DecisionRecord IDs,
 * strict reuse scoping (zero cross-subject / cross-rubric / cross-tenant reuse), and
 * release-identity drift quarantine.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-310 A3.1..A3.4: distinct evaluator vs authority IDs, strict reuse scoping, and release drift quarantine")
class DecisionAuthorityRecordAndQuarantineTest {

    @Mock
    private DecisionRecordRepository decisionRecordRepository;
    @Mock
    private ApprovalRequestRepository approvalRequestRepository;
    @Mock
    private ApprovalTimelineRepository timelineRepository;
    @Mock
    private OutboxEventPublisher outboxEventPublisher;

    private DecisionRecordService service;

    @BeforeEach
    void setUp() {
        service = new DecisionRecordService(
                decisionRecordRepository,
                approvalRequestRepository,
                timelineRepository,
                outboxEventPublisher,
                new ObjectMapper());
    }

    @Test
    @DisplayName("A3.1: records 4 strictly distinct evaluator/pricing/policy/authority IDs, refuses ID conflation, and blocks cross-rubric/cross-subject/cross-tenant reuse")
    void a31DistinctStageIdsAndZeroCrossRubricSubjectTenantReuse() {
        ApprovalRequest approval = approvalRequest(77L, "Q-310", "3", "tenant-a");
        when(approvalRequestRepository.findById(77L)).thenReturn(Optional.of(approval));
        when(decisionRecordRepository.existsByApprovalRequestIdAndVerdict(77L, DecisionVerdict.GRANTED))
                .thenReturn(false);
        when(timelineRepository.findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(77L))
                .thenReturn(List.of());
        when(decisionRecordRepository.save(any(DecisionRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        Instant effectiveAt = Instant.parse("2026-12-12T00:00:00Z");
        DecisionReuseKey keyRubricV1 = new DecisionReuseKey(
                "tenant-a", "QUOTE_APPROVAL", "Q-310", "3", "APPROVE",
                effectiveAt, "feat-hash-abc", "rubric-v1-sha", "eval-1.0", "cal-1.0");
        DecisionReuseKey keyRubricV2 = new DecisionReuseKey(
                "tenant-a", "QUOTE_APPROVAL", "Q-310", "3", "APPROVE",
                effectiveAt, "feat-hash-abc", "rubric-v2-sha", "eval-1.0", "cal-1.0");
        DecisionReuseKey keyOtherSubject = new DecisionReuseKey(
                "tenant-a", "QUOTE_APPROVAL", "Q-999", "3", "APPROVE",
                effectiveAt, "feat-hash-abc", "rubric-v1-sha", "eval-1.0", "cal-1.0");
        DecisionReuseKey keyOtherTenant = new DecisionReuseKey(
                "tenant-b", "QUOTE_APPROVAL", "Q-310", "3", "APPROVE",
                effectiveAt, "feat-hash-abc", "rubric-v1-sha", "eval-1.0", "cal-1.0");

        // Changing rubric version, subject, or tenant yields distinct canonical digests
        assertThat(keyRubricV1.canonicalDigest())
                .isNotEqualTo(keyRubricV2.canonicalDigest())
                .isNotEqualTo(keyOtherSubject.canonicalDigest())
                .isNotEqualTo(keyOtherTenant.canonicalDigest());

        AuthorityComparisonSnapshot snapshot = new AuthorityComparisonSnapshot(
                "DEAL_DESK",
                DecisionTierVocabulary.QUOTE_APPROVAL,
                new BigDecimal("0.99"),
                false,
                QuoteApprovalTier.CFO,
                List.of(QuoteApprovalTier.CFO, QuoteApprovalTier.SALES_VP),
                true,
                "GRANTED",
                DecisionTierComparator.compare(
                        DecisionTierVocabulary.QUOTE_APPROVAL, "DEAL_DESK",
                        DecisionTierVocabulary.QUOTE_APPROVAL, "CFO"));

        DecisionRecordService.ApprovalDecision approvalDecision = new DecisionRecordService.ApprovalDecision(
                DecisionVerdict.GRANTED, 77L, "Q-310", "user:cfo-1", "Approved with 2nd reviewer",
                Instant.parse("2026-12-12T10:00:00Z"), "ApprovalGranted", "evt-1", "corr-310");

        DecisionRecord saved = service.recordSeparatedAuthorityDecision(
                new DecisionRecordService.SeparatedAuthorityDecisionCommand(
                        approvalDecision,
                        "adv-eval-001",
                        "price-calc-002",
                        "policy-verdict-003",
                        "auth-action-004",
                        snapshot,
                        keyRubricV1,
                        "cap-v1",
                        "typesafe/jev",
                        "typesafe/jev",
                        "rel-approved-1",
                        "rel-approved-1"));

        DecisionRecordDto dto = DecisionRecordService.toDto(saved);
        assertThat(dto.getAdvisoryEvaluationId()).isEqualTo("adv-eval-001");
        assertThat(dto.getPricingCalculationId()).isEqualTo("price-calc-002");
        assertThat(dto.getPolicyVerdictId()).isEqualTo("policy-verdict-003");
        assertThat(dto.getAuthorizedActionId()).isEqualTo("auth-action-004");
        assertThat(dto.getAdvisoryTier()).isEqualTo("DEAL_DESK");
        assertThat(dto.getMinimumPolicyTier()).isEqualTo("CFO");
        assertThat(dto.getActualRouteTiers()).isEqualTo("CFO,SALES_VP");
        assertThat(dto.getHumanDisposition()).isEqualTo("GRANTED");
        assertThat(dto.isReleaseQuarantined()).isFalse();
        assertThat(dto.getCanonicalEvidenceDigest()).isEqualTo(keyRubricV1.canonicalDigest());

        // Conflating evaluator/advisory ID with authorized action ID is refused fail-closed
        assertThatThrownBy(() -> service.recordSeparatedAuthorityDecision(
                new DecisionRecordService.SeparatedAuthorityDecisionCommand(
                        approvalDecision,
                        "same-id-1",
                        "price-calc-002",
                        "policy-verdict-003",
                        "same-id-1",
                        snapshot,
                        keyRubricV1,
                        "cap-v1",
                        "typesafe/jev",
                        "typesafe/jev",
                        "rel-approved-1",
                        "rel-approved-1")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("DECISION_IDENTITY_CONFLATION");
                });

        // Strict scoped reuse: exact key matches; different rubric/subject/tenant yields ZERO reuse
        when(decisionRecordRepository
                .findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                        "tenant-a", keyRubricV1.canonicalDigest()))
                .thenReturn(List.of(saved));
        when(decisionRecordRepository
                .findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                        "tenant-a", keyRubricV2.canonicalDigest()))
                .thenReturn(List.of());
        when(decisionRecordRepository
                .findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                        "tenant-a", keyOtherSubject.canonicalDigest()))
                .thenReturn(List.of());
        when(decisionRecordRepository
                .findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                        "tenant-b", keyOtherTenant.canonicalDigest()))
                .thenReturn(List.of());

        assertThat(service.findReusableDecision(keyRubricV1)).isPresent();
        assertThat(service.findReusableDecision(keyRubricV2)).isEmpty();
        assertThat(service.findReusableDecision(keyOtherSubject)).isEmpty();
        assertThat(service.findReusableDecision(keyOtherTenant)).isEmpty();
    }

    @Test
    @DisplayName("A3.4: release-identity mismatch is quarantined, retains observed/returned identity verbatim, never infers observed release, and is excluded from reuse")
    void a34ReleaseIdentityDriftQuarantinedRetainedAndExcludedFromReuse() {
        ApprovalRequest approval = approvalRequest(88L, "Q-310-DRIFT", "4", "tenant-a");
        when(approvalRequestRepository.findById(88L)).thenReturn(Optional.of(approval));
        when(decisionRecordRepository.existsByApprovalRequestIdAndVerdict(88L, DecisionVerdict.GRANTED))
                .thenReturn(false);
        when(timelineRepository.findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(88L))
                .thenReturn(List.of());
        when(decisionRecordRepository.save(any(DecisionRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        DecisionReuseKey key = new DecisionReuseKey(
                "tenant-a", "QUOTE_APPROVAL", "Q-310-DRIFT", "4", "APPROVE",
                Instant.parse("2026-12-12T00:00:00Z"), "feat-hash-xyz", "rubric-v1", "eval-1.0", "cal-1.0");
        DecisionRecordService.ApprovalDecision decision = new DecisionRecordService.ApprovalDecision(
                DecisionVerdict.GRANTED, 88L, "Q-310-DRIFT", "user:cfo-1", "CFO approved",
                Instant.parse("2026-12-12T11:00:00Z"), "ApprovalGranted", "evt-88", "corr-88");

        // 1. typesafe/jev returns unapproved release -> quarantined, exact returned/observed identity retained
        DecisionRecord quarantined = service.recordSeparatedAuthorityDecision(
                new DecisionRecordService.SeparatedAuthorityDecisionCommand(
                        decision,
                        "adv-88",
                        "calc-88",
                        "verdict-88",
                        "action-88",
                        null,
                        key,
                        "cap-v2",
                        "typesafe/jev",
                        "typesafe/jev-canary",
                        "jev-release-2026-12-01",
                        "jev-release-2026-12-12-unapproved"));

        assertThat(quarantined.isReleaseQuarantined()).isTrue();
        assertThat(quarantined.getRequestedModelId()).isEqualTo("typesafe/jev");
        assertThat(quarantined.getReturnedModelId()).isEqualTo("typesafe/jev-canary");
        assertThat(quarantined.getApprovedReleaseId()).isEqualTo("jev-release-2026-12-01");
        assertThat(quarantined.getObservedReleaseId()).isEqualTo("jev-release-2026-12-12-unapproved");

        // Even if repository returned a quarantined row, findReusableDecision filters it out
        when(decisionRecordRepository
                .findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                        "tenant-a", key.canonicalDigest()))
                .thenReturn(List.of(quarantined));
        assertThat(service.findReusableDecision(key)).isEmpty();

        // 2. Missing observedReleaseId when approvedReleaseId is pinned -> quarantined, NEVER inferred/copied
        ReleaseIdentityVerification missingObserved = ReleaseIdentityVerification.verify(
                "cap-v2", "typesafe/jev", "typesafe/jev", "jev-release-2026-12-01", null);
        assertThat(missingObserved.quarantined()).isTrue();
        assertThat(missingObserved.observedReleaseId()).isNull();
        assertThat(missingObserved.observedReleaseInferred()).isFalse();
        assertThat(missingObserved.quarantineReason())
                .isEqualTo(ReleaseIdentityVerification.OBSERVED_RELEASE_UNVERIFIED);
    }

    private static ApprovalRequest approvalRequest(Long id, String quoteId, String quoteVersion, String tenantId) {
        ApprovalRequest req = ApprovalRequest.builder()
                .quoteId(quoteId)
                .quoteVersion(quoteVersion)
                .tenantId(tenantId)
                .approvalTier("CFO")
                .approvalType(ApprovalType.GOVERNANCE)
                .build();
        req.setId(id);
        return req;
    }
}
