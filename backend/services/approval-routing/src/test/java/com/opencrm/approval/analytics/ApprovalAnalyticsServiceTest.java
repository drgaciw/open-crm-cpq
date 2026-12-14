package com.opencrm.approval.analytics;

import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.PolicyComplianceResponse;
import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.SlaMetricsResponse;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.domain.PolicyException;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.PolicyExceptionRepository;
import com.opencrm.approval.service.ApprovalPrincipal;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-501 & DRG-504 ApprovalAnalyticsService")
class ApprovalAnalyticsServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");

    @Mock
    private ApprovalRequestRepository approvalRequestRepository;
    @Mock
    private PolicyExceptionRepository policyExceptionRepository;

    private ApprovalAnalyticsService service;

    @BeforeEach
    void setUp() {
        service = new ApprovalAnalyticsService(
                approvalRequestRepository,
                policyExceptionRepository,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("DRG-501: computes avg/p50/p95 turnaround, SLA met/breached, escalation rate, and per-tier breakdown")
    void slaMetricsComputesTurnaroundBreachAndEscalations() {
        authenticate("desk-1", TENANT_A, null, "DealDesk");

        // 1: DEAL_DESK approved in 2.00h (met SLA 4h)
        ApprovalRequest r1 = request(1L, TENANT_A, "DEAL_DESK", ApprovalStatus.APPROVED,
                Instant.parse("2026-10-10T08:00:00Z"), Instant.parse("2026-10-10T10:00:00Z"), null,
                Instant.parse("2026-10-10T12:00:00Z"), null, null);
        // 2: DEAL_DESK rejected in 4.00h (met SLA 6h)
        ApprovalRequest r2 = request(2L, TENANT_A, "DEAL_DESK", ApprovalStatus.REJECTED,
                Instant.parse("2026-10-11T08:00:00Z"), null, Instant.parse("2026-10-11T12:00:00Z"),
                Instant.parse("2026-10-11T14:00:00Z"), null, null);
        // 3: SALES_VP approved in 10.00h (breached SLA 6h, escalated from DEAL_DESK)
        ApprovalRequest r3 = request(3L, TENANT_A, "SALES_VP", ApprovalStatus.APPROVED,
                Instant.parse("2026-10-12T08:00:00Z"), Instant.parse("2026-10-12T18:00:00Z"), null,
                Instant.parse("2026-10-12T14:00:00Z"), "DEAL_DESK", Instant.parse("2026-10-12T15:00:00Z"));
        // 4: CFO pending, overdue SLA (submitted 2026-10-14T00:00Z, SLA 2026-10-15T00:00Z < NOW)
        ApprovalRequest r4 = request(4L, TENANT_A, "CFO", ApprovalStatus.PENDING,
                Instant.parse("2026-10-14T00:00:00Z"), null, null,
                Instant.parse("2026-10-15T00:00:00Z"), "SALES_VP", Instant.parse("2026-10-15T01:00:00Z"));
        // 5: Foreign tenant row that must NEVER leak even if returned
        ApprovalRequest foreign = request(5L, TENANT_B, "CFO", ApprovalStatus.APPROVED,
                Instant.parse("2026-10-10T00:00:00Z"), Instant.parse("2026-10-11T00:00:00Z"), null,
                Instant.parse("2026-10-10T01:00:00Z"), null, null);

        when(approvalRequestRepository.findByTenantIdAndDeletedFalse(TENANT_A))
                .thenReturn(List.of(r1, r2, r3, r4, foreign));

        SlaMetricsResponse metrics = service.getSlaMetrics(null, null, null, null);

        assertThat(metrics.tenantId()).isEqualTo(TENANT_A);
        assertThat(metrics.totalRequests()).isEqualTo(4);
        assertThat(metrics.decidedCount()).isEqualTo(3);
        assertThat(metrics.pendingCount()).isEqualTo(1);
        assertThat(metrics.approvedCount()).isEqualTo(2);
        assertThat(metrics.rejectedCount()).isEqualTo(1);
        // Turnaround durations: [2h, 4h, 10h] -> avg 5.33h, p50 4.00h, p95 10.00h
        assertThat(metrics.averageTurnaroundHours()).isEqualByComparingTo(new BigDecimal("5.33"));
        assertThat(metrics.p50TurnaroundHours()).isEqualByComparingTo(new BigDecimal("4.00"));
        assertThat(metrics.p95TurnaroundHours()).isEqualByComparingTo(new BigDecimal("10.00"));
        // SLA tracked=4, met=2 (r1,r2), breached=2 (r3 late + r4 pending overdue) -> 0.5000
        assertThat(metrics.slaTrackedCount()).isEqualTo(4);
        assertThat(metrics.slaMetCount()).isEqualTo(2);
        assertThat(metrics.slaBreachedCount()).isEqualTo(2);
        assertThat(metrics.slaBreachRate()).isEqualByComparingTo(new BigDecimal("0.5000"));
        // Escalated: r3 + r4 = 2 / 4 = 0.5000
        assertThat(metrics.escalatedCount()).isEqualTo(2);
        assertThat(metrics.escalationRate()).isEqualByComparingTo(new BigDecimal("0.5000"));

        assertThat(metrics.byTier())
                .extracting(tierSlaBreakdown -> tierSlaBreakdown.tier(), tierSlaBreakdown -> tierSlaBreakdown.totalRequests(), tierSlaBreakdown -> tierSlaBreakdown.decidedCount(),
                        tierSlaBreakdown -> tierSlaBreakdown.slaMetCount(), tierSlaBreakdown -> tierSlaBreakdown.slaBreachedCount(),
                        tierSlaBreakdown -> tierSlaBreakdown.escalatedCount(), tierSlaBreakdown -> tierSlaBreakdown.escalatedFromCount())
                .containsExactly(
                        tuple("CFO", 1L, 0L, 0L, 1L, 1L, 0L),
                        tuple("DEAL_DESK", 2L, 2L, 2L, 0L, 0L, 1L),
                        tuple("SALES_VP", 1L, 1L, 0L, 1L, 1L, 1L));
    }

    @Test
    @DisplayName("DRG-501: filters by ISO date/instant window, tier, status, and account scope; rejects invalid params")
    void slaMetricsFiltersAndValidation() {
        authenticate("vp-1", TENANT_A, "acct-1", "SalesVP");

        ApprovalRequest match = request(10L, TENANT_A, "SALES_VP", ApprovalStatus.APPROVED,
                Instant.parse("2026-10-12T08:00:00Z"), Instant.parse("2026-10-12T10:00:00Z"), null,
                Instant.parse("2026-10-12T12:00:00Z"), null, null);
        match.setAccountId("acct-1");
        ApprovalRequest wrongAccount = request(11L, TENANT_A, "SALES_VP", ApprovalStatus.APPROVED,
                Instant.parse("2026-10-12T08:00:00Z"), Instant.parse("2026-10-12T14:00:00Z"), null,
                Instant.parse("2026-10-12T12:00:00Z"), null, null);
        wrongAccount.setAccountId("acct-2");
        ApprovalRequest outsideWindow = request(12L, TENANT_A, "SALES_VP", ApprovalStatus.APPROVED,
                Instant.parse("2026-10-01T08:00:00Z"), Instant.parse("2026-10-01T10:00:00Z"), null,
                Instant.parse("2026-10-01T12:00:00Z"), null, null);
        outsideWindow.setAccountId("acct-1");

        when(approvalRequestRepository.findByTenantIdAndDeletedFalse(TENANT_A))
                .thenReturn(List.of(match, wrongAccount, outsideWindow));

        SlaMetricsResponse filtered = service.getSlaMetrics("2026-10-10", "2026-10-13", "sales_vp", "approved");
        assertThat(filtered.totalRequests()).isEqualTo(1);
        assertThat(filtered.averageTurnaroundHours()).isEqualByComparingTo(new BigDecimal("2.00"));
        assertThat(filtered.tierFilter()).isEqualTo("SALES_VP");
        assertThat(filtered.statusFilter()).isEqualTo("APPROVED");

        assertThatThrownBy(() -> service.getSlaMetrics("2026-10-15", "2026-10-10", null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE");
        assertThatThrownBy(() -> service.getSlaMetrics("not-a-date", null, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.BAD_REQUEST, "INVALID_DATE_FILTER");
        assertThatThrownBy(() -> service.getSlaMetrics(null, null, null, "BOGUS"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.BAD_REQUEST, "INVALID_STATUS_FILTER");
    }

    @Test
    @DisplayName("DRG-501 & DRG-504: missing tenant claim fails closed with 403 TENANT_REQUIRED and reads nothing")
    void missingTenantReturns403WithoutQueryingRepositories() {
        authenticate("desk-no-tid", null, null, "DealDesk");

        assertThatThrownBy(() -> service.getSlaMetrics(null, null, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        assertThatThrownBy(() -> service.getPolicyCompliance(null, null, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.FORBIDDEN, "TENANT_REQUIRED");

        verifyNoInteractions(approvalRequestRepository, policyExceptionRepository);
    }

    @Test
    @DisplayName("DRG-504: aggregates PolicyException and ApprovalRequest by approver and policy/reason with filters")
    void policyComplianceAggregatesExceptionsAndBreaches() {
        authenticate("admin-1", TENANT_A, null, "Admin");

        PolicyException activeEx = exception(101L, TENANT_A, "Q-1", 50L, "vp-1",
                "Strategic enterprise discount", Instant.parse("2026-10-10T09:00:00Z"),
                Instant.parse("2026-10-20T09:00:00Z"));
        PolicyException expiredEx = exception(102L, TENANT_A, "Q-2", 50L, "desk-1",
                "Bridge renewal exception", Instant.parse("2026-10-05T09:00:00Z"),
                Instant.parse("2026-10-12T09:00:00Z"));
        PolicyException foreignEx = exception(103L, TENANT_B, "Q-9", 50L, "vp-1",
                "Other tenant", Instant.parse("2026-10-10T09:00:00Z"), Instant.parse("2026-10-20T09:00:00Z"));

        ApprovalRequest approvedReq = request(201L, TENANT_A, "SALES_VP", ApprovalStatus.APPROVED,
                Instant.parse("2026-10-11T10:00:00Z"), Instant.parse("2026-10-11T12:00:00Z"), null,
                Instant.parse("2026-10-12T10:00:00Z"), null, null);
        approvedReq.setApproverId("vp-1");
        approvedReq.setBreachTypes("DISCOUNT_PERCENT,MARGIN_FLOOR");
        approvedReq.setReason("Discount 35% exceeds 20%");

        ApprovalRequest rejectedReq = request(202L, TENANT_A, "DEAL_DESK", ApprovalStatus.REJECTED,
                Instant.parse("2026-10-12T10:00:00Z"), null, Instant.parse("2026-10-12T11:00:00Z"),
                Instant.parse("2026-10-13T10:00:00Z"), null, null);
        rejectedReq.setApproverId("desk-1");
        rejectedReq.setBreachTypes("DISCOUNT_PERCENT");
        rejectedReq.setReason("Too deep");

        when(policyExceptionRepository.findByTenantIdAndDeletedFalse(TENANT_A))
                .thenReturn(List.of(activeEx, expiredEx, foreignEx));
        when(approvalRequestRepository.findByTenantIdAndDeletedFalse(TENANT_A))
                .thenReturn(List.of(approvedReq, rejectedReq));

        PolicyComplianceResponse report = service.getPolicyCompliance(null, null, null, null);

        assertThat(report.totalPolicyExceptions()).isEqualTo(2);
        assertThat(report.activePolicyExceptions()).isEqualTo(1);
        assertThat(report.expiredPolicyExceptions()).isEqualTo(1);
        assertThat(report.totalApprovalRequests()).isEqualTo(2);
        assertThat(report.approvedCount()).isEqualTo(1);
        assertThat(report.rejectedCount()).isEqualTo(1);
        assertThat(report.byApprover())
                .extracting(approverComplianceSummary -> approverComplianceSummary.approverId(), approverComplianceSummary -> approverComplianceSummary.exceptionCount(),
                        approverComplianceSummary -> approverComplianceSummary.approvalRequestCount(), approverComplianceSummary -> approverComplianceSummary.approvedCount(),
                        approverComplianceSummary -> approverComplianceSummary.rejectedCount())
                .containsExactly(
                        tuple("desk-1", 1L, 1L, 0L, 1L),
                        tuple("vp-1", 1L, 1L, 1L, 0L));
        assertThat(report.byPolicyAndReason())
                .extracting(policyReasonSummary -> policyReasonSummary.category(), policyReasonSummary -> policyReasonSummary.key(), policyReasonSummary -> policyReasonSummary.count())
                .containsExactly(
                        tuple("POLICY_EXCEPTION", "POLICY:50", 2L),
                        tuple("APPROVAL_BREACH", "DISCOUNT_PERCENT", 2L),
                        tuple("APPROVAL_BREACH", "MARGIN_FLOOR", 1L));
        assertThat(report.entries()).hasSize(4);

        // Policy filter isolates strictly to matching policy exceptions
        PolicyComplianceResponse policyOnly = service.getPolicyCompliance(null, null, "vp-1", 50L);
        assertThat(policyOnly.totalPolicyExceptions()).isEqualTo(1);
        assertThat(policyOnly.totalApprovalRequests()).isZero();
        assertThat(policyOnly.entries()).singleElement()
                .extracting(complianceDetailRow -> complianceDetailRow.recordId())
                .isEqualTo(101L);
    }

    @Test
    @DisplayName("DRG-504: CSV export prevents formula injection on =, +, -, @, tab, CR and applies RFC-4180 quoting")
    void csvExportSanitizesAllFormulaPrefixes() {
        assertThat(ApprovalAnalyticsService.csvCell("=CMD|' /C calc'!A0")).isEqualTo("'=CMD|' /C calc'!A0");
        assertThat(ApprovalAnalyticsService.csvCell("+SUM(A1:A2)")).isEqualTo("'+SUM(A1:A2)");
        assertThat(ApprovalAnalyticsService.csvCell("-2+3")).isEqualTo("'-2+3");
        assertThat(ApprovalAnalyticsService.csvCell("@SUM(1+1)")).isEqualTo("'@SUM(1+1)");
        assertThat(ApprovalAnalyticsService.csvCell("\t=1+1")).isEqualTo("'\t=1+1");
        assertThat(ApprovalAnalyticsService.csvCell("\r=1+1")).isEqualTo("\"'\r=1+1\"");
        assertThat(ApprovalAnalyticsService.csvCell("=HYPERLINK(\"http://evil\",\"click\"),note"))
                .isEqualTo("\"'=HYPERLINK(\"\"http://evil\"\",\"\"click\"\"),note\"");
        assertThat(ApprovalAnalyticsService.csvCell("plain text")).isEqualTo("plain text");
        assertThat(ApprovalAnalyticsService.csvCell(null)).isEmpty();
    }

    private static void authenticate(String subject, String tenantId, String accountId, String... roles) {
        Jwt.Builder builder = Jwt.withTokenValue("analytics-test")
                .header("alg", "none")
                .subject(subject)
                .claim("oid", TestTokens.oidOf(subject))
                .claim("azp", TestTokens.USER_CLIENT_ID)
                .claim("scp", TestTokens.USER_SCOPE)
                .claim("roles", List.of(roles))
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(600));
        if (tenantId != null) {
            builder.claim("tid", tenantId);
        }
        if (accountId != null) {
            builder.claim(ApprovalPrincipal.ACCOUNT_CLAIM, accountId);
        }
        Jwt jwt = builder.build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, new EntraRoleAuthorities("roles").convert(jwt)));
    }

    private static ApprovalRequest request(Long id, String tenantId, String tier, ApprovalStatus status,
                                           Instant submittedAt, Instant approvedAt, Instant rejectedAt,
                                           Instant slaDeadline, String escalatedFromTier, Instant escalatedAt) {
        ApprovalRequest req = ApprovalRequest.builder()
                .quoteId("Q-" + id)
                .approvalType(ApprovalType.QUOTE)
                .status(status)
                .tenantId(tenantId)
                .requesterId("rep-1")
                .approvalTier(tier)
                .submittedAt(submittedAt)
                .approvedAt(approvedAt)
                .rejectedAt(rejectedAt)
                .slaDeadline(slaDeadline)
                .escalatedFromTier(escalatedFromTier)
                .escalatedAt(escalatedAt)
                .build();
        req.setId(id);
        return req;
    }

    private static PolicyException exception(Long id, String tenantId, String quoteId, Long policyId,
                                             String recordedBy, String justification, Instant createdAt, Instant expiresAt) {
        PolicyException ex = PolicyException.builder()
                .tenantId(tenantId)
                .quoteId(quoteId)
                .quoteVersion(1L)
                .policyId(policyId)
                .justification(justification)
                .recordedBy(recordedBy)
                .expiresAt(expiresAt)
                .build();
        ex.setId(id);
        ex.setCreatedAt(createdAt);
        return ex;
    }
}
