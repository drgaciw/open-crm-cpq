package com.opencrm.approval.service;

import com.opencrm.approval.controller.InternalApprovalVerificationController;
import com.opencrm.approval.domain.ApprovalMatrix;
import com.opencrm.approval.domain.ApprovalMatrixRule;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.MatrixStatus;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.PeriodPolicyFacts;
import com.opencrm.approval.domain.PolicyExceptionGrant;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.domain.PolicyThreshold;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.domain.QuotePolicyDecision;
import com.opencrm.approval.domain.QuotePolicyEvaluator;
import com.opencrm.approval.domain.QuoteVersionFacts;
import com.opencrm.approval.domain.ThresholdType;
import com.opencrm.approval.dto.ApprovalRefVerificationDto;
import com.opencrm.approval.dto.ApprovalRefVerificationScope;
import com.opencrm.approval.dto.ApprovalRefVerificationStatus;
import com.opencrm.approval.dto.ApprovalRequestDto;
import com.opencrm.approval.dto.PolicyBreachRequest;
import com.opencrm.approval.dto.SubmitForApprovalRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapper;
import com.opencrm.approval.repository.ApprovalMatrixRepository;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1025 (A3 + A8, T07..T08, T18..T19): Digest-bound approval verification and per-period breach union")
class ApprovalDigestBindingAndPerPeriodUnionTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String SELLER_OID = "22222222-2222-4222-8222-222222222222";
    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    @AfterEach
    void clearSecurity() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("T07: Quote A approval reused on Quote B in same tenant/account, or with mismatched accountId/policyVersion/lifecycleRevision/calculationDigest ($80->$79), fails verification cleanly")
    void t07DigestScopeAndQuoteMismatchFailVerification() {
        ApprovalRequestRepository repo = mock(ApprovalRequestRepository.class);
        ApprovalRefVerificationService verifier = new ApprovalRefVerificationService(repo);

        ApprovalRequest approvedQuoteA = ApprovalRequest.builder()
                .quoteId("Q-A")
                .quoteVersion("v3")
                .tenantId(TENANT_A)
                .accountId("ACC-1")
                .approvalType(ApprovalType.DISCOUNT)
                .status(ApprovalStatus.APPROVED)
                .requesterId("seller-1")
                .policyVersion("pol-2026-v2")
                .lifecycleRevision("rev-3")
                .calculationDigest("sha256:price-80-digest")
                .build();
        approvedQuoteA.setId(101L);
        approvedQuoteA.setUuid("apr-uuid-101");
        when(repo.findByUuidAndDeletedFalse("apr-uuid-101")).thenReturn(Optional.of(approvedQuoteA));

        // Exact matching scope -> VALID_APPROVED
        ApprovalRefVerificationScope matchingScope = new ApprovalRefVerificationScope(
                "ACC-1", "v3", "rev-3", "pol-2026-v2", "sha256:price-80-digest");
        ApprovalRefVerificationDto ok = verifier.verify(
                "apr-uuid-101", TENANT_A, "DISCOUNT", List.of("Q-A"), matchingScope);
        assertThat(ok.valid()).isTrue();
        assertThat(ok.status()).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);

        // Same tenant + same account, but Quote B instead of Quote A -> QUOTE_MISMATCH
        ApprovalRefVerificationDto wrongQuote = verifier.verify(
                "apr-uuid-101", TENANT_A, "DISCOUNT", List.of("Q-B"), matchingScope);
        assertThat(wrongQuote.valid()).isFalse();
        assertThat(wrongQuote.status()).isEqualTo(ApprovalRefVerificationStatus.QUOTE_MISMATCH);

        // $80 -> $79 calculation digest drift -> BINDING_MISMATCH
        ApprovalRefVerificationScope driftedPrice = new ApprovalRefVerificationScope(
                "ACC-1", "v3", "rev-3", "pol-2026-v2", "sha256:price-79-digest");
        ApprovalRefVerificationDto drifted = verifier.verify(
                "apr-uuid-101", TENANT_A, "DISCOUNT", List.of("Q-A"), driftedPrice);
        assertThat(drifted.valid()).isFalse();
        assertThat(drifted.status()).isEqualTo(ApprovalRefVerificationStatus.BINDING_MISMATCH);

        // Different policyVersion -> BINDING_MISMATCH
        ApprovalRefVerificationScope differentPolicy = new ApprovalRefVerificationScope(
                "ACC-1", "v3", "rev-3", "pol-2026-v3", "sha256:price-80-digest");
        assertThat(verifier.verify("apr-uuid-101", TENANT_A, "DISCOUNT", List.of("Q-A"), differentPolicy).status())
                .isEqualTo(ApprovalRefVerificationStatus.BINDING_MISMATCH);

        // Different lifecycleRevision -> BINDING_MISMATCH
        ApprovalRefVerificationScope differentRev = new ApprovalRefVerificationScope(
                "ACC-1", "v3", "rev-4", "pol-2026-v2", "sha256:price-80-digest");
        assertThat(verifier.verify("apr-uuid-101", TENANT_A, "DISCOUNT", List.of("Q-A"), differentRev).status())
                .isEqualTo(ApprovalRefVerificationStatus.BINDING_MISMATCH);

        // Different accountId -> BINDING_MISMATCH
        ApprovalRefVerificationScope differentAcc = new ApprovalRefVerificationScope(
                "ACC-OTHER", "v3", "rev-3", "pol-2026-v2", "sha256:price-80-digest");
        assertThat(verifier.verify("apr-uuid-101", TENANT_A, "DISCOUNT", List.of("Q-A"), differentAcc).status())
                .isEqualTo(ApprovalRefVerificationStatus.BINDING_MISMATCH);
    }

    @Test
    @DisplayName("T08: Repeating identical save with same calculationDigest keeps existing APPROVED decision valid; drifted digest opens new PENDING re-approval")
    void t08IdenticalRepeatPreservesApprovalWhileDriftedDigestTriggersReApproval() {
        ApprovalMatrixRepository matrixRepo = mock(ApprovalMatrixRepository.class);
        ApprovalRequestRepository requestRepo = mock(ApprovalRequestRepository.class);
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        ApprovalRequestMapper mapper = Mappers.getMapper(ApprovalRequestMapper.class);
        ApprovalMatrixService matrixService = new ApprovalMatrixService(
                matrixRepo, requestRepo, mapper, outbox, new CurrentActor("approval-routing", false));

        ApprovalMatrix matrix = ApprovalMatrix.builder()
                .id(10L)
                .tenantId(TENANT_A)
                .status(MatrixStatus.ACTIVE)
                .matrixVersion(1)
                .rules(new ArrayList<>(List.of(
                        ApprovalMatrixRule.builder()
                                .breachType("DISCOUNT_PERCENT")
                                .stepOrder(1)
                                .stepMode(MatrixStepMode.SERIAL)
                                .approverRole(QuoteApprovalTier.DEAL_DESK)
                                .build())))
                .build();
        when(matrixRepo.findByTenantIdAndStatusAndDeletedFalse(TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(matrix));

        ApprovalRequest existingApproved = ApprovalRequest.builder()
                .quoteId("Q-88")
                .quoteVersion("2")
                .tenantId(TENANT_A)
                .accountId("ACC-1")
                .approvalType(ApprovalType.DISCOUNT)
                .status(ApprovalStatus.APPROVED)
                .approvalTier("DEAL_DESK")
                .requesterId(SELLER_OID)
                .policyVersion("pol-v1")
                .lifecycleRevision("rev-2")
                .calculationDigest("sha256:digest-80")
                .build();
        existingApproved.setId(500L);

        when(requestRepo.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any())).thenAnswer(inv -> {
            java.util.Collection<ApprovalStatus> statuses = inv.getArgument(1);
            if (statuses.contains(ApprovalStatus.APPROVED)) {
                return List.of(existingApproved);
            }
            return List.of();
        });
        AtomicLong seq = new AtomicLong(600L);
        when(requestRepo.save(any(ApprovalRequest.class))).thenAnswer(inv -> {
            ApprovalRequest saved = inv.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(seq.getAndIncrement());
            }
            return saved;
        });

        TestCallers.signInServiceInTenant("quote-service", TENANT_A, "Internal.Invoke");

        // 1. Identical repeat save with same calculationDigest -> preserves existing APPROVED decision!
        SubmitForApprovalRequest identical = SubmitForApprovalRequest.builder()
                .quoteId("Q-88")
                .quoteVersion("2")
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .actingUserId(SELLER_OID)
                .quoteTenantId(TENANT_A)
                .quoteAccountId("ACC-1")
                .policyVersion("pol-v1")
                .lifecycleRevision("rev-2")
                .calculationDigest("sha256:digest-80")
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("10000"))
                        .build()))
                .build();
        List<ApprovalRequestDto> repeated = matrixService.submitForApproval(identical);
        assertThat(repeated).hasSize(1);
        assertThat(repeated.getFirst().getId()).isEqualTo(500L);
        assertThat(repeated.getFirst().getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(repeated.getFirst().getCalculationDigest()).isEqualTo("sha256:digest-80");

        // 2. Drifted calculationDigest ($80 -> $79) -> opens new PENDING re-approval bound to new digest!
        SubmitForApprovalRequest drifted = SubmitForApprovalRequest.builder()
                .quoteId("Q-88")
                .quoteVersion("2")
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .actingUserId(SELLER_OID)
                .quoteTenantId(TENANT_A)
                .quoteAccountId("ACC-1")
                .policyVersion("pol-v1")
                .lifecycleRevision("rev-2")
                .calculationDigest("sha256:digest-79")
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("10000"))
                        .build()))
                .build();
        List<ApprovalRequestDto> reapproval = matrixService.submitForApproval(drifted);
        assertThat(reapproval).hasSize(1);
        assertThat(reapproval.getFirst().getId()).isEqualTo(600L);
        assertThat(reapproval.getFirst().getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(reapproval.getFirst().getCalculationDigest()).isEqualTo("sha256:digest-79");
        assertThat(reapproval.getFirst().getPolicyVersion()).isEqualTo("pol-v1");
        assertThat(reapproval.getFirst().getLifecycleRevision()).isEqualTo("rev-2");
    }

    @Test
    @DisplayName("T18/T19: Per-period evaluation prevents high-margin period from hiding failing period, enforces expired exception & DRG-1011 second approver, and derives union of required approver tiers")
    void t18AndT19PerPeriodBreachIsolationSecondApproverAndUnionOfTiers() {
        CommercialPolicy policy = CommercialPolicy.builder()
                .id(7L)
                .name("Enterprise Policy")
                .policyVersion(2)
                .status(PolicyStatus.ACTIVE)
                .effectiveDate(LocalDate.of(2026, 1, 1))
                .thresholds(List.of(
                        PolicyThreshold.builder().thresholdType(ThresholdType.DISCOUNT_PERCENT).limitValue(new BigDecimal("15")).build(),
                        PolicyThreshold.builder().thresholdType(ThresholdType.MARGIN_FLOOR).limitValue(new BigDecimal("25")).build(),
                        PolicyThreshold.builder().thresholdType(ThresholdType.TERM_MONTHS).limitValue(new BigDecimal("36")).build()))
                .build();

        // Period 1 fails margin floor (24% < 25%) and absolute floor ($73.33 < $73.34), Period 2 is healthy (50% margin) -> BLOCKED!
        QuoteVersionFacts failingFloor = new QuoteVersionFacts(
                "Q-RAMP-1", 1L, TENANT_A, null, null, null,
                new BigDecimal("10"), new BigDecimal("40"), 12, List.of(), LocalDate.of(2026, 6, 1),
                List.of(
                        new PeriodPolicyFacts("P1", new BigDecimal("20"), new BigDecimal("24"), 12, List.of(),
                                new BigDecimal("73.34"), new BigDecimal("73.33"), new BigDecimal("15000")),
                        new PeriodPolicyFacts("P2", new BigDecimal("5"), new BigDecimal("50"), 12, List.of(),
                                new BigDecimal("73.34"), new BigDecimal("120.00"), new BigDecimal("15000"))));

        // Expired exception does NOT waive Period 1 breach
        PolicyExceptionGrant expired = new PolicyExceptionGrant(
                "Q-RAMP-1", 1L, 7L, TENANT_A, NOW.minusSeconds(60));
        QuotePolicyDecision blocked = QuotePolicyEvaluator.evaluateQuote(failingFloor, List.of(policy), List.of(expired), NOW);
        assertThat(blocked.verdict()).isEqualTo(PolicyVerdict.BLOCKED);
        assertThat(blocked.breaches()).anyMatch(b -> "P1".equals(b.periodId()) && "MARGIN_BELOW_FLOOR".equals(b.reasonCode()));
        assertThat(blocked.breaches()).anyMatch(b -> "P1".equals(b.periodId()) && "ABSOLUTE_FLOOR_BREACHED".equals(b.reasonCode()));

        // Active exception waives policy breach, but DRG-1011 requiresSecondApprover() stays TRUE
        PolicyExceptionGrant active = new PolicyExceptionGrant(
                "Q-RAMP-1", 1L, 7L, TENANT_A, NOW.plusSeconds(3600));
        QuotePolicyDecision waived = QuotePolicyEvaluator.evaluateQuote(failingFloor, List.of(policy), List.of(active), NOW);
        assertThat(waived.requiresSecondApprover()).isTrue();
        assertThat(waived.waivedBreaches()).isNotEmpty();

        // Union of required approver tiers across multiple breaching periods (P1 discount -> step 1 DEAL_DESK; P2 term -> step 2 SALES_VP)
        QuoteVersionFacts multiBreach = new QuoteVersionFacts(
                "Q-RAMP-2", 1L, TENANT_A, null, null, null,
                new BigDecimal("5"), new BigDecimal("40"), 12, List.of(), LocalDate.of(2026, 6, 1),
                List.of(
                        new PeriodPolicyFacts("P1", new BigDecimal("20"), new BigDecimal("35"), 12, List.of(),
                                null, new BigDecimal("80.00"), new BigDecimal("20000")),
                        new PeriodPolicyFacts("P2", new BigDecimal("5"), new BigDecimal("45"), 48, List.of(),
                                null, new BigDecimal("95.00"), new BigDecimal("60000"))));
        QuotePolicyDecision reqApproval = QuotePolicyEvaluator.evaluateQuote(multiBreach, List.of(policy));
        assertThat(reqApproval.verdict()).isEqualTo(PolicyVerdict.REQUIRES_APPROVAL);
        assertThat(reqApproval.breaches()).extracting("periodId").containsExactlyInAnyOrder("P1", "P2");

        ApprovalMatrixResolver.ResolvedRoute route = ApprovalMatrixResolver.resolve(
                10L, 1,
                List.of(
                        new ApprovalMatrixResolver.Rule("DISCOUNT_PERCENT", BigDecimal.ZERO, new BigDecimal("100000"),
                                1, MatrixStepMode.SERIAL, QuoteApprovalTier.DEAL_DESK),
                        new ApprovalMatrixResolver.Rule("TERM_MONTHS", BigDecimal.ZERO, new BigDecimal("100000"),
                                2, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP)),
                List.of(
                        new ApprovalMatrixResolver.RoutedBreach("DISCOUNT_PERCENT", new BigDecimal("20000")),
                        new ApprovalMatrixResolver.RoutedBreach("TERM_MONTHS", new BigDecimal("60000"))));
        assertThat(route.steps()).hasSize(2);
        assertThat(route.requiredTiers()).containsExactly(QuoteApprovalTier.DEAL_DESK, QuoteApprovalTier.SALES_VP);
    }

    @Test
    @DisplayName("Internal verify controller preserves 4-arg delegation when unscoped and forwards calculationDigest/pricingDigest aliases into ApprovalRefVerificationScope")
    void internalVerifyControllerForwardsBindingScopeAndAliases() {
        ApprovalRequestRepository repo = mock(ApprovalRequestRepository.class);
        ApprovalRefVerificationService service = new ApprovalRefVerificationService(repo);
        InternalApprovalVerificationController controller = new InternalApprovalVerificationController(service);

        ApprovalRequest approved = ApprovalRequest.builder()
                .quoteId("Q-99")
                .quoteVersion("v5")
                .tenantId(TENANT_A)
                .accountId("ACC-99")
                .approvalType(ApprovalType.DISCOUNT)
                .status(ApprovalStatus.APPROVED)
                .requesterId(SELLER_OID)
                .policyVersion("pol-v9")
                .lifecycleRevision("rev-5")
                .calculationDigest("sha256:calc-99")
                .build();
        approved.setId(99L);
        approved.setUuid("apr-uuid-99");
        when(repo.findByUuidAndDeletedFalse("apr-uuid-99")).thenReturn(Optional.of(approved));

        // Unscoped call stays compatible with legacy callers
        var legacyOk = controller.verify("apr-uuid-99", TENANT_A, "DISCOUNT", List.of("Q-99"),
                null, null, null, null, null, null, null);
        assertThat(legacyOk.getData().valid()).isTrue();
        assertThat(legacyOk.getData().status()).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);

        // Aliased revision + pricingDigest matching stored row -> VALID_APPROVED
        var scopedOk = controller.verify("apr-uuid-99", TENANT_A, "DISCOUNT", List.of("Q-99"),
                "ACC-99", null, "v5", "rev-5", "pol-v9", null, "sha256:calc-99");
        assertThat(scopedOk.getData().valid()).isTrue();
        assertThat(scopedOk.getData().status()).isEqualTo(ApprovalRefVerificationStatus.VALID_APPROVED);

        // Aliased pricingDigest mismatch -> BINDING_MISMATCH
        var scopedDrift = controller.verify("apr-uuid-99", TENANT_A, "DISCOUNT", List.of("Q-99"),
                "ACC-99", null, "v5", "rev-5", "pol-v9", null, "sha256:calc-98");
        assertThat(scopedDrift.getData().valid()).isFalse();
        assertThat(scopedDrift.getData().status()).isEqualTo(ApprovalRefVerificationStatus.BINDING_MISMATCH);
    }
}
