package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalMatrix;
import com.opencrm.approval.domain.ApprovalMatrixRule;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.MatrixStatus;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.dto.ApprovalRequestDto;
import com.opencrm.approval.dto.PolicyBreachRequest;
import com.opencrm.approval.dto.SubmitForApprovalRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapper;
import com.opencrm.approval.repository.ApprovalMatrixRepository;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/** DRG-443 / DRG-444: step order, rejection and SLA on rows a matrix submission creates. */
@ExtendWith(MockitoExtension.class)
@DisplayName("Matrix route gating")
class MatrixRouteGatingTest {

    @Mock
    private ApprovalMatrixRepository matrices;
    @Mock
    private ApprovalRequestRepository requests;
    @Mock
    private ApprovalRequestMapper mapper;
    @Mock
    private OutboxEventPublisher outbox;

    private final List<ApprovalRequest> store = new ArrayList<>();
    private ApprovalMatrixService matrixService;
    private ApprovalService decisions;

    @BeforeEach
    void setUp() {
        CurrentActor actor = new CurrentActor("service:approval-routing", false);
        matrixService = new ApprovalMatrixService(matrices, requests, mapper, outbox, actor);
        decisions = new ApprovalService(requests, outbox, mapper, actor);
        lenient().when(requests.save(any(ApprovalRequest.class))).thenAnswer(invocation -> {
            ApprovalRequest row = invocation.getArgument(0);
            if (row.getId() == null) {
                row.setId(store.size() + 1L);
                store.add(row);
            }
            return row;
        });
        lenient().when(requests.findById(any())).thenAnswer(invocation -> find(invocation.getArgument(0)));
        lenient().when(requests.findByQuoteIdAndQuoteVersionAndDeletedFalse(any(), any())).thenAnswer(invocation ->
                store.stream().filter(row -> row.getQuoteId().equals(invocation.getArgument(0))
                        && invocation.getArgument(1).equals(row.getQuoteVersion())).toList());
        lenient().when(requests.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any())).thenAnswer(invocation -> {
            java.util.Collection<?> statuses = invocation.getArgument(1);
            return store.stream().filter(row -> row.getQuoteId().equals(invocation.getArgument(0))
                    && statuses.contains(row.getStatus())).toList();
        });
        lenient().when(requests.findPendingVisibleToTenant(any())).thenAnswer(_ -> pending());
        lenient().when(requests.findByStatus(ApprovalStatus.PENDING)).thenAnswer(_ -> pending());
        lenient().when(requests.findScopedByStatus(any(), any(), any())).thenAnswer(_ -> pending());
        lenient().when(requests.findScopedByTierAndStatus(any(), any(), any(), any())).thenAnswer(invocation ->
                pending().stream().filter(row -> row.getApprovalTier().equals(invocation.getArgument(0))).toList());
        lenient().when(requests.findByStatusAndDeletedFalseAndSlaDeadlineLessThanEqual(any(), any()))
                .thenAnswer(invocation -> pending().stream().filter(row -> row.getSlaDeadline() != null
                        && !row.getSlaDeadline().isAfter(invocation.getArgument(1))).toList());
        lenient().when(mapper.toDto(any())).thenAnswer(invocation -> dto(invocation.getArgument(0)));
        lenient().when(mapper.toDtoList(any())).thenAnswer(invocation -> {
            List<ApprovalRequest> rows = invocation.getArgument(0);
            return rows.stream().map(MatrixRouteGatingTest::dto).toList();
        });
    }

    @AfterEach
    void signOut() {
        MatrixSessions.clear();
    }

    @Test
    @DisplayName("a later serial step cannot be approved, rejected or escalated before the earlier one is approved")
    void aWaitingStepCannotBeDecided() {
        submit(serial(), "7");
        MatrixSessions.user("vp", MatrixSessions.TENANT_A, "SalesVP");

        assertRefused("APPROVAL_STEP_WAITING", () -> decisions.approve(2L));
        assertRefused("APPROVAL_STEP_WAITING", () -> decisions.reject(2L, "no"));
        assertRefused("APPROVAL_STEP_WAITING", () -> decisions.escalate(2L));
        assertThat(store.get(1).getStatus()).isEqualTo(ApprovalStatus.PENDING);

        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        decisions.approve(1L);
        MatrixSessions.user("vp", MatrixSessions.TENANT_A, "SalesVP");
        assertThat(decisions.approve(2L).getStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    @DisplayName("no pending list shows a step until the earlier one is approved")
    void pendingListsHideAWaitingStep() {
        submit(serial(), "7");
        MatrixSessions.user("vp", MatrixSessions.TENANT_A, "SalesVP");

        assertThat(matrixService.listPendingApprovals(null, null)).isEmpty();
        assertThat(matrixService.listPendingApprovals(QuoteApprovalTier.SALES_VP)).isEmpty();
        assertThat(decisions.getPendingApprovals()).extracting(request -> request.getId()).containsExactly(1L);
        assertThat(decisions.getPendingApprovalsByTier("SALES_VP")).isEmpty();

        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        decisions.approve(1L);
        MatrixSessions.user("vp", MatrixSessions.TENANT_A, "SalesVP");
        assertThat(matrixService.listPendingApprovals(null, null))
                .extracting(request -> request.getId()).containsExactly(2L);
    }

    @Test
    @DisplayName("a rejection cancels the pending siblings, so a revised quote version can be routed")
    void rejectionCancelsPendingSiblings() {
        submit(parallelThenSerial(), "7");
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");

        decisions.reject(1L, "too steep");

        assertThat(store).extracting(approvalRequest -> approvalRequest.getStatus()).containsExactly(
                ApprovalStatus.REJECTED, ApprovalStatus.CANCELLED, ApprovalStatus.CANCELLED);
        assertThat(submit(parallelThenSerial(), "8")).extracting(request -> request.getId())
                .containsExactly(4L, 5L, 6L);
    }

    @Test
    @DisplayName("a pending row left over from a rejected route is not listed or decidable, and resubmission replaces it")
    void aLeftoverSiblingOfARejectionIsDead() {
        submit(parallelThenSerial(), "7");
        // A rejection at the submission timestamp blocks its siblings. The replacement
        // route must be strictly later even when the clock has not ticked between calls.
        Instant original = Instant.now().minusSeconds(60);
        store.forEach(row -> row.setSubmittedAt(original));
        store.get(0).reject("desk", "too steep");
        store.get(0).setRejectedAt(original);
        MatrixSessions.user("cfo", MatrixSessions.TENANT_A, "CFO");

        assertThat(matrixService.listPendingApprovals(null, null)).isEmpty();
        assertRefused("APPROVAL_ROUTE_REJECTED", () -> decisions.approve(2L));

        assertThat(submit(parallelThenSerial(), "7")).extracting(request -> request.getId())
                .containsExactly(4L, 5L, 6L);
        assertThat(store.get(1).getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        MatrixSessions.user("cfo", MatrixSessions.TENANT_A, "CFO");
        assertThat(matrixService.listPendingApprovals(null, null))
                .extracting(request -> request.getId()).containsExactly(5L);
    }

    @Test
    @DisplayName("the SLA clock of a step starts when it becomes actionable, and the sweep escalates it")
    void slaStartsWhenTheStepBecomesActionable() {
        Instant before = Instant.now();
        submit(serial(), "7");
        ApprovalRequest first = store.get(0);
        ApprovalRequest second = store.get(1);
        assertThat(first.getSlaDeadline()).isBetween(before.plus(Duration.ofHours(24)),
                Instant.now().plus(Duration.ofHours(24)));
        assertThat(first.getEscalationPath()).isEqualTo("DEAL_DESK,SALES_VP,CFO");
        assertThat(second.getSlaDeadline()).isNull();
        assertThat(second.getEscalationPath()).isEqualTo("SALES_VP,CFO");

        Instant decidedAt = before.plus(Duration.ofHours(10));
        decisions.setClock(Clock.fixed(decidedAt, ZoneOffset.UTC));
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        decisions.approve(1L);
        assertThat(second.getSlaDeadline()).isEqualTo(decidedAt.plus(Duration.ofHours(24)));

        decisions.setClock(Clock.fixed(decidedAt.plus(Duration.ofHours(25)), ZoneOffset.UTC));
        assertThat(decisions.escalateDue()).isEqualTo(1);
        assertThat(second.getApprovalTier()).isEqualTo("CFO");
    }

    @Test
    @DisplayName("a step opens only after every role in the earlier parallel step has approved")
    void aParallelStepMustFinishBeforeTheNext() {
        submit(parallelThenSerial(), "7");
        MatrixSessions.user("cfo", MatrixSessions.TENANT_A, "CFO");

        decisions.approve(1L);
        assertRefused("APPROVAL_STEP_WAITING", () -> decisions.approve(3L));
        assertThat(store.get(2).getSlaDeadline()).isNull();

        decisions.approve(2L);
        assertThat(store.get(2).getSlaDeadline()).isNotNull();
        assertThat(decisions.approve(3L).getStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    private List<ApprovalRequestDto> submit(ApprovalMatrix matrix, String quoteVersion) {
        when(matrices.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(matrix));
        MatrixSessions.service("quote-service");
        return matrixService.submitForApproval(SubmitForApprovalRequest.builder()
                .quoteId("100")
                .quoteVersion(quoteVersion)
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .quoteTenantId(MatrixSessions.TENANT_A)
                .actingUserId(com.opencrm.security.test.TestTokens.oidOf("seller"))
                .matrixId(42L)
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("25000"))
                        .build()))
                .build());
    }

    private Optional<ApprovalRequest> find(Long id) {
        return store.stream().filter(row -> id.equals(row.getId())).findFirst();
    }

    private List<ApprovalRequest> pending() {
        return store.stream().filter(row -> row.getStatus() == ApprovalStatus.PENDING).toList();
    }

    private static void assertRefused(String code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(code);
    }

    private static ApprovalRequestDto dto(ApprovalRequest row) {
        return ApprovalRequestDto.builder().id(row.getId()).status(row.getStatus())
                .approvalTier(row.getApprovalTier()).build();
    }

    private static ApprovalMatrix serial() {
        return matrix(rule(1, MatrixStepMode.SERIAL, QuoteApprovalTier.DEAL_DESK),
                rule(2, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP));
    }

    private static ApprovalMatrix parallelThenSerial() {
        return matrix(rule(1, MatrixStepMode.PARALLEL, QuoteApprovalTier.DEAL_DESK),
                rule(1, MatrixStepMode.PARALLEL, QuoteApprovalTier.CFO),
                rule(2, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP));
    }

    private static ApprovalMatrix matrix(ApprovalMatrixRule... rules) {
        ApprovalMatrix matrix = ApprovalMatrix.builder().name("route").status(MatrixStatus.ACTIVE)
                .matrixVersion(1).tenantId(MatrixSessions.TENANT_A).build();
        matrix.setId(42L);
        for (ApprovalMatrixRule rule : rules) {
            matrix.addRule(rule);
        }
        return matrix;
    }

    private static ApprovalMatrixRule rule(int order, MatrixStepMode mode, QuoteApprovalTier role) {
        return ApprovalMatrixRule.builder().breachType("DISCOUNT_PERCENT").stepOrder(order)
                .stepMode(mode).approverRole(role).build();
    }
}
