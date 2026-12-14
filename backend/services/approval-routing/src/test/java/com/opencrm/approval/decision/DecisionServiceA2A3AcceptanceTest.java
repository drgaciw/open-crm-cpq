package com.opencrm.approval.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.domain.ApprovalMatrix;
import com.opencrm.approval.domain.ApprovalMatrixRule;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.domain.AuthorityComparisonSnapshot;
import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.DecisionTierComparator;
import com.opencrm.approval.domain.DecisionTierComparator.ComparisonOutcome;
import com.opencrm.approval.domain.DecisionTierVocabulary;
import com.opencrm.approval.domain.MatrixStatus;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.PolicyException;
import com.opencrm.approval.domain.PolicyExceptionGrant;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.domain.PolicyThreshold;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.domain.QuotePolicyDecision;
import com.opencrm.approval.domain.QuotePolicyEvaluator;
import com.opencrm.approval.domain.QuoteVersionFacts;
import com.opencrm.approval.domain.ThresholdType;
import com.opencrm.approval.dto.ApprovalRequestDto;
import com.opencrm.approval.dto.PolicyBreachRequest;
import com.opencrm.approval.dto.SubmitForApprovalRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapper;
import com.opencrm.approval.repository.ApprovalMatrixRepository;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.ApprovalTimelineRepository;
import com.opencrm.approval.repository.CommercialPolicyRepository;
import com.opencrm.approval.repository.PolicyExceptionRepository;
import com.opencrm.approval.service.ApprovalMatrixResolver;
import com.opencrm.approval.service.ApprovalMatrixService;
import com.opencrm.approval.service.CommercialAuthorityPolicyService;
import com.opencrm.approval.service.CommercialAuthorityPolicyService.AdvisorySignal;
import com.opencrm.approval.service.CommercialAuthorityPolicyService.DriftRecomputationResult;
import com.opencrm.approval.service.CommercialAuthorityPolicyService.PriorAuthorizationContext;
import com.opencrm.approval.service.PolicyExceptionService;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Wave 55 (W55.1) Loop 3 end-to-end acceptance regression suite for {@code approval-routing}
 * exercising {@link CommercialAuthorityPolicyService}, {@link QuotePolicyEvaluator},
 * {@link ApprovalMatrixService}, {@link PolicyExceptionService}, and {@link DecisionRecordService}
 * across A2.1, A2.2, A2.3, A3.1, and A3.4.
 */
@Tag("unit")
@DisplayName("Wave 55 Loop 3 Acceptance Suite (approval-routing): A2.1..A2.3 Commercial Authority & A3.1/A3.4 Decision Record Quarantine")
class DecisionServiceA2A3AcceptanceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final String SELLER_OID = "33333333-3333-4333-8333-333333333333";
    private static final Instant NOW = Instant.parse("2026-12-12T15:00:00Z");

    private CommercialAuthorityPolicyService authorityService;
    private PolicyExceptionService policyExceptionService;
    private ApprovalMatrixService approvalMatrixService;
    private DecisionRecordService decisionRecordService;

    private ApprovalMatrixRepository matrixRepo;
    private ApprovalRequestRepository requestRepo;
    private DecisionRecordRepository decisionRecordRepo;
    private ApprovalTimelineRepository timelineRepo;
    private OutboxEventPublisher outbox;

    @BeforeEach
    void setUp() {
        authorityService = new CommercialAuthorityPolicyService();
        matrixRepo = mock(ApprovalMatrixRepository.class);
        requestRepo = mock(ApprovalRequestRepository.class);
        decisionRecordRepo = mock(DecisionRecordRepository.class);
        timelineRepo = mock(ApprovalTimelineRepository.class);
        outbox = mock(OutboxEventPublisher.class);

        policyExceptionService = new PolicyExceptionService(
                mock(PolicyExceptionRepository.class),
                mock(CommercialPolicyRepository.class),
                outbox,
                new CurrentActor("approval-routing", false));

        approvalMatrixService = new ApprovalMatrixService(
                matrixRepo,
                requestRepo,
                Mappers.getMapper(ApprovalRequestMapper.class),
                outbox,
                new CurrentActor("approval-routing", false));

        decisionRecordService = new DecisionRecordService(
                decisionRecordRepo,
                requestRepo,
                timelineRepo,
                outbox,
                new ObjectMapper());
    }

    @AfterEach
    void clearSecurity() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("A2.1: 0.99 DEAL_DESK advice vs binding CFO + parallel 2nd reviewer -> invariant route across enabled/disabled/absent/reversed advice; single vote cannot complete")
    void a2_1_bindingRouteInvariantUnderAllAdvisoryStatesAndParallelSecondReviewerRequired() {
        ApprovalMatrix matrix = ApprovalMatrix.builder()
                .id(101L)
                .tenantId(TENANT_A)
                .status(MatrixStatus.ACTIVE)
                .matrixVersion(1)
                .rules(new ArrayList<>(List.of(
                        ApprovalMatrixRule.builder()
                                .breachType("DISCOUNT_PERCENT")
                                .amountMin(BigDecimal.ZERO)
                                .amountMax(new BigDecimal("1000000"))
                                .stepOrder(1)
                                .stepMode(MatrixStepMode.PARALLEL)
                                .approverRole(QuoteApprovalTier.CFO)
                                .build(),
                        ApprovalMatrixRule.builder()
                                .breachType("DISCOUNT_PERCENT")
                                .amountMin(BigDecimal.ZERO)
                                .amountMax(new BigDecimal("1000000"))
                                .stepOrder(1)
                                .stepMode(MatrixStepMode.PARALLEL)
                                .approverRole(QuoteApprovalTier.SALES_VP)
                                .build())))
                .build();
        when(matrixRepo.findByTenantIdAndStatusAndDeletedFalse(TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(matrix));
        when(requestRepo.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any())).thenReturn(List.of());
        AtomicLong seq = new AtomicLong(700L);
        when(requestRepo.save(any(ApprovalRequest.class))).thenAnswer(inv -> {
            ApprovalRequest saved = inv.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(seq.getAndIncrement());
            }
            return saved;
        });

        TestCallers.signInServiceInTenant("quote-service", TENANT_A, "Internal.Invoke");
        List<ApprovalRequestDto> routed = approvalMatrixService.submitForApproval(SubmitForApprovalRequest.builder()
                .quoteId("Q-A21")
                .quoteVersion("3")
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .actingUserId(SELLER_OID)
                .quoteTenantId(TENANT_A)
                .quoteAccountId("ACC-1")
                .policyVersion("pol-v2")
                .lifecycleRevision("rev-3")
                .calculationDigest("sha256:q-a21-digest")
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("250000"))
                        .build()))
                .build());
        assertThat(routed).extracting(request -> request.getApprovalTier())
                .containsExactly(QuoteApprovalTier.CFO.name(), QuoteApprovalTier.SALES_VP.name());

        ApprovalMatrixResolver.ResolvedRoute resolvedRoute = ApprovalMatrixResolver.resolve(
                101L, 1,
                List.of(
                        new ApprovalMatrixResolver.Rule("DISCOUNT_PERCENT", BigDecimal.ZERO, new BigDecimal("1000000"),
                                1, MatrixStepMode.PARALLEL, QuoteApprovalTier.CFO),
                        new ApprovalMatrixResolver.Rule("DISCOUNT_PERCENT", BigDecimal.ZERO, new BigDecimal("1000000"),
                                1, MatrixStepMode.PARALLEL, QuoteApprovalTier.SALES_VP)),
                List.of(new ApprovalMatrixResolver.RoutedBreach("DISCOUNT_PERCENT", new BigDecimal("250000"))));

        QuotePolicyDecision decision = new QuotePolicyDecision(
                PolicyVerdict.REQUIRES_APPROVAL, List.of(), List.of(7L), List.of());

        AuthorityComparisonSnapshot enabledAdvice = authorityService.evaluateAuthority(
                decision, resolvedRoute,
                new AdvisorySignal("DEAL_DESK", DecisionTierVocabulary.QUOTE_APPROVAL, new BigDecimal("0.99"), true),
                "PENDING");
        AuthorityComparisonSnapshot disabledAdvice = authorityService.evaluateAuthority(
                decision, resolvedRoute, AdvisorySignal.disabled(), "PENDING");
        AuthorityComparisonSnapshot absentAdvice = authorityService.evaluateAuthority(
                decision, resolvedRoute, null, "PENDING");
        AuthorityComparisonSnapshot reversedAdvice = authorityService.evaluateAuthority(
                decision, resolvedRoute,
                new AdvisorySignal("CFO", DecisionTierVocabulary.QUOTE_APPROVAL, new BigDecimal("0.99"), true),
                "PENDING");

        for (AuthorityComparisonSnapshot snap : List.of(enabledAdvice, disabledAdvice, absentAdvice, reversedAdvice)) {
            assertThat(snap.minimumPolicyTier()).isEqualTo(QuoteApprovalTier.CFO);
            assertThat(snap.actualRouteTiers()).containsExactly(QuoteApprovalTier.CFO, QuoteApprovalTier.SALES_VP);
            assertThat(snap.requiresParallelSecondReviewer()).isTrue();
        }
        assertThat(enabledAdvice.advisoryTier()).isEqualTo("DEAL_DESK");
        assertThat(disabledAdvice.advisoryDisabledOrAbsent()).isTrue();
        assertThat(absentAdvice.advisoryDisabledOrAbsent()).isTrue();

        // Single vote or duplicate approver NEVER completes parallel 2-reviewer route
        ApprovalRequest cfoApproved = ApprovalRequest.builder()
                .quoteId("Q-A21").approvalTier("CFO").status(ApprovalStatus.APPROVED).approverId("user:cfo-1").build();
        ApprovalRequest vpPending = ApprovalRequest.builder()
                .quoteId("Q-A21").approvalTier("SALES_VP").status(ApprovalStatus.PENDING).build();
        ApprovalRequest sameApproverSecond = ApprovalRequest.builder()
                .quoteId("Q-A21").approvalTier("SALES_VP").status(ApprovalStatus.APPROVED).approverId("user:cfo-1").build();
        ApprovalRequest distinctVpApproved = ApprovalRequest.builder()
                .quoteId("Q-A21").approvalTier("SALES_VP").status(ApprovalStatus.APPROVED).approverId("user:vp-2").build();

        assertThat(authorityService.isRouteComplete(List.of(cfoApproved), true)).isFalse();
        assertThat(authorityService.isRouteComplete(List.of(cfoApproved, vpPending), true)).isFalse();
        assertThat(authorityService.isRouteComplete(List.of(cfoApproved, sameApproverSecond), true)).isFalse();
        assertThat(authorityService.isRouteComplete(List.of(cfoApproved, distinctVpApproved), true)).isTrue();
    }

    @Test
    @DisplayName("A2.2: Expired exception (expiresAt <= asOf) or drifted amount/digest rejects stale auth, recomputes server policy, retains prior evidence, and ignores advisory retry")
    void a2_2_expiredExceptionAndCommercialDriftFailClosedWithRetainedEvidenceAndAdvisoryIgnored() {
        CommercialPolicy policy = CommercialPolicy.builder()
                .id(12L)
                .name("Margin & Discount Policy")
                .policyVersion(1)
                .status(PolicyStatus.ACTIVE)
                .effectiveDate(LocalDate.of(2026, 1, 1))
                .thresholds(List.of(
                        PolicyThreshold.builder().thresholdType(ThresholdType.DISCOUNT_PERCENT).limitValue(new BigDecimal("15")).build(),
                        PolicyThreshold.builder().thresholdType(ThresholdType.MARGIN_FLOOR).limitValue(new BigDecimal("25")).build()))
                .build();

        PolicyException expiredEntity = PolicyException.builder()
                .tenantId(TENANT_A).quoteId("Q-A22").quoteVersion(2L).policyId(12L)
                .expiresAt(NOW).justification("Old quarter").recordedBy("user:dd-1").build();
        // expiresAt == asOf is strictly expired
        assertThat(policyExceptionService.isActiveAt(expiredEntity, NOW)).isFalse();

        PolicyExceptionGrant expiredGrant = new PolicyExceptionGrant("Q-A22", 2L, 12L, TENANT_A, NOW);
        PriorAuthorizationContext prior = new PriorAuthorizationContext(
                "Q-A22", 2L, "sha256:digest-old", new BigDecimal("100000.00"),
                "decision-prior-55", List.of(expiredGrant));

        QuoteVersionFacts currentFacts = new QuoteVersionFacts(
                "Q-A22", 2L, TENANT_A, null, null, null,
                new BigDecimal("28"), new BigDecimal("22"), 12, List.of(), LocalDate.of(2026, 12, 12));

        DriftRecomputationResult drift = authorityService.recomputeOnStaleOrDrift(
                prior,
                currentFacts,
                "sha256:digest-drifted",
                new BigDecimal("92000.00"),
                List.of(policy),
                NOW,
                new AdvisorySignal("DEAL_DESK", DecisionTierVocabulary.QUOTE_APPROVAL, new BigDecimal("0.98"), true));

        assertThat(drift.staleAuthorizationRejected()).isTrue();
        assertThat(drift.reasonCodes()).containsExactlyInAnyOrder(
                CommercialAuthorityPolicyService.STALE_EXCEPTION_EXPIRED,
                CommercialAuthorityPolicyService.COMMERCIAL_INPUT_DRIFT,
                CommercialAuthorityPolicyService.ADVISORY_CANNOT_WAIVE_POLICY);
        assertThat(drift.recomputedDecision().verdict()).isEqualTo(PolicyVerdict.BLOCKED);
        assertThat(drift.retainedPriorDecisionId()).isEqualTo("decision-prior-55");
        assertThat(drift.retainedPriorDigest()).isEqualTo("sha256:digest-old");
        assertThat(drift.retainedExpiredExceptions()).containsExactly(expiredGrant);
        assertThat(drift.advisoryRetryIgnored()).isTrue();
    }

    @Test
    @DisplayName("A2.3: DISCOUNT_REVIEW:VP_SALES vs QUOTE_APPROVAL:SALES_VP remain strictly incomparable vocabularies (equivalent=false)")
    void a2_3_distinctWorkflowVocabulariesAreNeverEquatedByStringSimilarity() {
        DecisionTierComparator.ComparisonResult direct = DecisionTierComparator.compare(
                DecisionTierVocabulary.DISCOUNT_REVIEW, "VP_SALES",
                DecisionTierVocabulary.QUOTE_APPROVAL, "SALES_VP");
        assertThat(direct.outcome()).isEqualTo(ComparisonOutcome.INCOMPARABLE_VOCABULARIES);
        assertThat(direct.equivalent()).isFalse();

        ApprovalMatrixResolver.ResolvedRoute route = ApprovalMatrixResolver.resolve(
                10L, 1,
                List.of(new ApprovalMatrixResolver.Rule("DISCOUNT_PERCENT", BigDecimal.ZERO, new BigDecimal("500000"),
                        1, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP)),
                List.of(new ApprovalMatrixResolver.RoutedBreach("DISCOUNT_PERCENT", new BigDecimal("50000"))));

        AuthorityComparisonSnapshot snapshot = authorityService.evaluateAuthority(
                new QuotePolicyDecision(PolicyVerdict.REQUIRES_APPROVAL, List.of(), List.of(1L), List.of()),
                route,
                new AdvisorySignal("VP_SALES", DecisionTierVocabulary.DISCOUNT_REVIEW, new BigDecimal("0.95"), true),
                "PENDING");
        assertThat(snapshot.vocabularyComparison()).isNotNull();
        assertThat(snapshot.vocabularyComparison().outcome()).isEqualTo(ComparisonOutcome.INCOMPARABLE_VOCABULARIES);
        assertThat(snapshot.vocabularyComparison().equivalent()).isFalse();
    }

    @Test
    @DisplayName("A3.1 & A3.4: Distinct immutable IDs, zero cross-subject/rubric/tenant reuse, release-drift quarantine excluded from reuse, inferred release never labeled observed")
    void a3_1AndA3_4DistinctIdsZeroCrossReuseAndReleaseQuarantine() {
        ApprovalRequest approvedReq = ApprovalRequest.builder()
                .quoteId("Q-A31").quoteVersion("4").tenantId(TENANT_A)
                .approvalTier("CFO").approvalType(ApprovalType.GOVERNANCE).build();
        approvedReq.setId(901L);
        when(requestRepo.findById(901L)).thenReturn(Optional.of(approvedReq));
        when(decisionRecordRepo.existsByApprovalRequestIdAndVerdict(901L, DecisionVerdict.GRANTED)).thenReturn(false);
        when(timelineRepo.findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(901L)).thenReturn(List.of());
        when(decisionRecordRepo.save(any(DecisionRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        DecisionReuseKey keyA = new DecisionReuseKey(
                TENANT_A, "QUOTE_APPROVAL", "Q-A31", "4", "APPROVE",
                NOW, "sha256:feat-same", "rubric-v1", "jev-1.13", "cal-1");
        DecisionReuseKey keyOtherSubject = new DecisionReuseKey(
                TENANT_A, "QUOTE_APPROVAL", "Q-OTHER", "4", "APPROVE",
                NOW, "sha256:feat-same", "rubric-v1", "jev-1.13", "cal-1");
        DecisionReuseKey keyOtherRubric = new DecisionReuseKey(
                TENANT_A, "QUOTE_APPROVAL", "Q-A31", "4", "APPROVE",
                NOW, "sha256:feat-same", "rubric-v2", "jev-1.13", "cal-1");
        DecisionReuseKey keyOtherTenant = new DecisionReuseKey(
                TENANT_B, "QUOTE_APPROVAL", "Q-A31", "4", "APPROVE",
                NOW, "sha256:feat-same", "rubric-v1", "jev-1.13", "cal-1");

        DecisionRecordService.ApprovalDecision baseDecision = new DecisionRecordService.ApprovalDecision(
                DecisionVerdict.GRANTED, 901L, "Q-A31", "user:cfo-1", "Approved",
                NOW, "ApprovalGranted", "evt-901", "corr-901");

        // Conflated IDs refused fail-closed
        assertThatThrownBy(() -> decisionRecordService.recordSeparatedAuthorityDecision(
                new DecisionRecordService.SeparatedAuthorityDecisionCommand(
                        baseDecision, "dup-id", "calc-1", "verdict-1", "dup-id",
                        null, keyA, "cap-v1", "typesafe/jev", "typesafe/jev", "jev-2026.11", "jev-2026.11")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("DECISION_IDENTITY_CONFLATION");
                });

        // Clean matching release recorded with 4 strictly distinct immutable IDs
        DecisionRecord valid = decisionRecordService.recordSeparatedAuthorityDecision(
                new DecisionRecordService.SeparatedAuthorityDecisionCommand(
                        baseDecision, "adv-901", "calc-901", "verdict-901", "action-901",
                        null, keyA, "cap-v1", "typesafe/jev", "typesafe/jev", "jev-2026.11", "jev-2026.11"));
        assertThat(valid.isReleaseQuarantined()).isFalse();
        assertThat(valid.getAdvisoryEvaluationId()).isEqualTo("adv-901");
        assertThat(valid.getPricingCalculationId()).isEqualTo("calc-901");
        assertThat(valid.getPolicyVerdictId()).isEqualTo("verdict-901");
        assertThat(valid.getAuthorizedActionId()).isEqualTo("action-901");

        when(decisionRecordRepo.findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                TENANT_A, keyA.canonicalDigest())).thenReturn(List.of(valid));
        when(decisionRecordRepo.findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                TENANT_A, keyOtherSubject.canonicalDigest())).thenReturn(List.of());
        when(decisionRecordRepo.findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                TENANT_A, keyOtherRubric.canonicalDigest())).thenReturn(List.of());
        when(decisionRecordRepo.findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                TENANT_B, keyOtherTenant.canonicalDigest())).thenReturn(List.of());

        assertThat(decisionRecordService.findReusableDecision(keyA)).isPresent();
        assertThat(decisionRecordService.findReusableDecision(keyOtherSubject)).isEmpty();
        assertThat(decisionRecordService.findReusableDecision(keyOtherRubric)).isEmpty();
        assertThat(decisionRecordService.findReusableDecision(keyOtherTenant)).isEmpty();

        // A3.4: Release-identity drift (selector typesafe/jev, unapproved release) quarantined & excluded from reuse
        DecisionRecord quarantined = decisionRecordService.recordSeparatedAuthorityDecision(
                new DecisionRecordService.SeparatedAuthorityDecisionCommand(
                        baseDecision, "adv-902", "calc-902", "verdict-902", "action-902",
                        null, keyA, "cap-v1", "typesafe/jev", "typesafe/jev", "jev-2026.11", "jev-2026.12-unapproved"));
        assertThat(quarantined.isReleaseQuarantined()).isTrue();
        assertThat(quarantined.getObservedReleaseId()).isEqualTo("jev-2026.12-unapproved");

        when(decisionRecordRepo.findByTenantIdAndCanonicalEvidenceDigestAndReleaseQuarantinedFalseOrderByRecordedAtDescIdDesc(
                TENANT_A, keyA.canonicalDigest())).thenReturn(List.of(quarantined));
        assertThat(decisionRecordService.findReusableDecision(keyA)).isEmpty();

        // A3.4: Absent observed release is NEVER inferred from approvedReleaseId
        ReleaseIdentityVerification unverified = ReleaseIdentityVerification.verify(
                "cap-v1", "typesafe/jev", "typesafe/jev", "jev-2026.11", null);
        assertThat(unverified.quarantined()).isTrue();
        assertThat(unverified.observedReleaseId()).isNull();
        assertThat(unverified.observedReleaseInferred()).isFalse();
    }
}
