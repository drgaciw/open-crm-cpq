package com.opencrm.approval.service;

import com.opencrm.approval.ApprovalRoutingApplication;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.domain.ThresholdType;
import com.opencrm.approval.dto.ApprovalMatrixDto;
import com.opencrm.approval.dto.ApprovalRequestDto;
import com.opencrm.approval.dto.DefineApprovalMatrixRequest;
import com.opencrm.approval.dto.MatrixRuleRequest;
import com.opencrm.approval.dto.PolicyBreachRequest;
import com.opencrm.approval.dto.SubmitForApprovalRequest;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real PostgreSQL: define a matrix, submit a route, and read the approver inbox. */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ApprovalRoutingApplication.class, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.security.mode=dev",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.jev.enabled=false",
        "opencrm.jev.discount-tier-shadow.enabled=false"
})
class ApprovalMatrixSubmissionIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=approval");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "4");
    }

    @Autowired
    private ApprovalMatrixService matrices;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ApprovalService approvals;
    @Autowired
    private PlatformTransactionManager transactions;

    @AfterEach
    void signOut() {
        MatrixSessions.clear();
    }

    @Test
    void submitPersistsSerialRouteAndInboxHidesTheWaitingStep() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        ApprovalMatrixDto defined = matrices.define(DefineApprovalMatrixRequest.builder()
                .name("Serial discount")
                .rules(List.of(
                        rule(1, MatrixStepMode.SERIAL, QuoteApprovalTier.DEAL_DESK),
                        rule(2, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP)))
                .build());
        assertThat(defined.getMatrixVersion()).isEqualTo(1);

        MatrixSessions.service("quote-service");
        List<ApprovalRequestDto> created = matrices.submitForApproval(submit(defined.getId()));
        assertThat(created).extracting(ApprovalRequestDto::getStatus)
                .containsExactly(com.opencrm.approval.domain.ApprovalStatus.PENDING,
                        com.opencrm.approval.domain.ApprovalStatus.PENDING);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE topic = 'cpq.approval.requested' AND payload LIKE ?",
                Integer.class, "%\"quoteId\":\"42\"%")).isEqualTo(1);

        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        assertThat(inboxForQuote("42")).extracting(ApprovalRequestDto::getApprovalTier)
                .containsExactly("DEAL_DESK");

        MatrixSessions.user("vp", MatrixSessions.TENANT_A, "SalesVP");
        assertThat(inboxForQuote("42")).isEmpty();

        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        approvals.approve(created.get(0).getId());

        MatrixSessions.user("vp", MatrixSessions.TENANT_A, "SalesVP");
        assertThat(inboxForQuote("42")).extracting(ApprovalRequestDto::getApprovalTier)
                .containsExactly("SALES_VP");

        MatrixSessions.user("other", MatrixSessions.TENANT_B, "DealDesk");
        assertThat(matrices.listPendingApprovals(null, null)).isEmpty();
        MatrixSessions.service("quote-service");
        assertThatThrownBy(() -> matrices.submitForApproval(SubmitForApprovalRequest.builder()
                .quoteId("42")
                .quoteVersion("7")
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .quoteTenantId(MatrixSessions.TENANT_B)
                .actingUserId(com.opencrm.security.test.TestTokens.oidOf("seller"))
                .actingUserId(com.opencrm.security.test.TestTokens.oidOf("seller"))
                .matrixId(defined.getId())
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("25000"))
                        .build()))
                .build()))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);
    }

    @Test
    void parallelSubmitShowsBothRolesInTheInbox() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        ApprovalMatrixDto defined = matrices.define(DefineApprovalMatrixRequest.builder()
                .name("Parallel discount " + System.nanoTime())
                .rules(List.of(
                        rule(1, MatrixStepMode.PARALLEL, QuoteApprovalTier.DEAL_DESK),
                        rule(1, MatrixStepMode.PARALLEL, QuoteApprovalTier.CFO)))
                .build());

        MatrixSessions.service("quote-service");
        List<ApprovalRequestDto> created = matrices.submitForApproval(SubmitForApprovalRequest.builder()
                .quoteId("99")
                .quoteVersion("1")
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .quoteTenantId(MatrixSessions.TENANT_A)
                .actingUserId(com.opencrm.security.test.TestTokens.oidOf("seller"))
                .matrixId(defined.getId())
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("25000"))
                        .build()))
                .build());
        assertThat(created).hasSize(2).allMatch(row -> row.getStatus() == com.opencrm.approval.domain.ApprovalStatus.PENDING);

        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        assertThat(inboxForQuote("99")).extracting(ApprovalRequestDto::getApprovalTier)
                .containsExactly("DEAL_DESK");

        MatrixSessions.user("cfo", MatrixSessions.TENANT_A, "CFO");
        assertThat(matrices.listPendingApprovals("CFO", null)).extracting(ApprovalRequestDto::getApprovalTier)
                .containsExactly("CFO");
    }

    @Test
    void sweepEscalatesAMatrixRequestAfterItsSlaWindow() {
        List<ApprovalRequestDto> created = route("301", MatrixStepMode.SERIAL,
                QuoteApprovalTier.DEAL_DESK, QuoteApprovalTier.SALES_VP);
        Long first = created.get(0).getId();
        jdbc.update("UPDATE approval_requests SET sla_deadline = sla_deadline - INTERVAL '25 hours' WHERE id = ?",
                first);

        approvals.escalateDue();

        assertThat(jdbc.queryForObject("SELECT approval_tier FROM approval_requests WHERE id = ?",
                String.class, first)).isEqualTo("SALES_VP");
    }

    /**
     * Two approvers of one parallel step decide in overlapping transactions. Without a lock on the route each sees
     * the other as still pending and nobody starts the next step's SLA clock.
     */
    @Test
    void overlappingParallelApprovalsStartTheNextStepClock() throws Exception {
        List<ApprovalRequestDto> created = route("302", MatrixStepMode.PARALLEL,
                QuoteApprovalTier.DEAL_DESK, QuoteApprovalTier.SALES_VP, QuoteApprovalTier.SALES_VP);
        TransactionTemplate tx = new TransactionTemplate(transactions);
        CountDownLatch firstDecided = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> first = pool.submit(() -> {
                MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
                tx.executeWithoutResult(status -> {
                    approvals.approve(created.get(0).getId());
                    firstDecided.countDown();
                    await(release);
                });
            });
            assertThat(firstDecided.await(30, TimeUnit.SECONDS)).isTrue();
            Future<?> second = pool.submit(() -> {
                MatrixSessions.user("vp", MatrixSessions.TENANT_A, "SalesVP");
                approvals.approve(created.get(1).getId());
            });
            assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM approval_requests WHERE id = ? AND sla_deadline IS NOT NULL",
                Integer.class, created.get(2).getId())).isEqualTo(1);
    }

    /** Roles before the last share step 1 in the given mode; the last role is a serial step 2. */
    private List<ApprovalRequestDto> route(String quoteId, MatrixStepMode mode, QuoteApprovalTier... roles) {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        List<MatrixRuleRequest> rules = new java.util.ArrayList<>();
        for (int i = 0; i < roles.length; i++) {
            boolean last = i == roles.length - 1;
            rules.add(rule(last ? 2 : 1, last ? MatrixStepMode.SERIAL : mode, roles[i]));
        }
        ApprovalMatrixDto defined = matrices.define(DefineApprovalMatrixRequest.builder()
                .name("Route " + quoteId)
                .rules(rules)
                .build());
        MatrixSessions.service("quote-service");
        return matrices.submitForApproval(SubmitForApprovalRequest.builder()
                .quoteId(quoteId)
                .quoteVersion("1")
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .quoteTenantId(MatrixSessions.TENANT_A)
                .actingUserId(com.opencrm.security.test.TestTokens.oidOf("seller"))
                .matrixId(defined.getId())
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("25000"))
                        .build()))
                .build());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private List<ApprovalRequestDto> inboxForQuote(String quoteId) {
        return matrices.listPendingApprovals(null, null).stream()
                .filter(row -> quoteId.equals(row.getQuoteId()))
                .toList();
    }

    private static SubmitForApprovalRequest submit(Long matrixId) {
        return SubmitForApprovalRequest.builder()
                .quoteId("42")
                .quoteVersion("7")
                .verdict(PolicyVerdict.REQUIRES_APPROVAL)
                .quoteTenantId(MatrixSessions.TENANT_A)
                .actingUserId(com.opencrm.security.test.TestTokens.oidOf("seller"))
                .matrixId(matrixId)
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .amount(new BigDecimal("25000"))
                        .build()))
                .build();
    }

    private static MatrixRuleRequest rule(int order, MatrixStepMode mode, QuoteApprovalTier role) {
        return MatrixRuleRequest.builder()
                .breachType(ThresholdType.DISCOUNT_PERCENT)
                .amountMin(BigDecimal.ZERO)
                .amountMax(new BigDecimal("100000"))
                .stepOrder(order)
                .stepMode(mode)
                .approverRole(role)
                .build();
    }
}
