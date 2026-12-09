package com.opencrm.approval.amendment;

import com.opencrm.approval.ApprovalRoutingApplication;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.AmendmentApprovalView;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.opencrm.audit.AuditTrailService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-560 PostgreSQL 16 integration test proving {@link ApprovalType#CONTRACT_MODIFICATION} persistence
 * with {@code line_id = null} in the existing {@code approval_requests} table (zero Flyway migrations)
 * and {@code PENDING -> SUPERSEDED} revision invalidation leaving {@code APPROVED} rows untouched.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = {
        ApprovalRoutingApplication.class,
        AmendmentApprovalIntegrationTest.FactsStub.class
}, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.security.mode=dev",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.jev.enabled=false",
        "opencrm.jev.discount-tier-shadow.enabled=false"
})
@DisplayName("DRG-560 AmendmentApproval PostgreSQL 16 integration tests")
class AmendmentApprovalIntegrationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";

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
    private AmendmentApprovalService service;

    @Autowired
    private ScriptedAmendmentFacts facts;

    @Autowired
    private ApprovalRequestRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AuditTrailService auditTrailService;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("persists CONTRACT_MODIFICATION with line_id=null, leaves no-trigger empty, and supersedes PENDING without mutating APPROVED")
    void persistsContractModificationAndSupersedesPendingOnly() {
        String sellerOid = TestTokens.oidOf("seller-1");
        facts.put("Q-AMEND-NO-TRIGGER", false, false);

        // 1. No OQ17 trigger -> 0 rows persisted. Body flags would have required approval; the quote does not.
        EvaluateAndSubmitResponse noTrigger = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-NO-TRIGGER", TENANT_A, sellerOid, "1", "USD",
                true, true, null, null, true, null));
        assertThat(noTrigger.approvalRequired()).isFalse();
        assertThat(noTrigger.approvalRef()).isNull();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM approval_requests WHERE quote_id = ?",
                Integer.class, "Q-AMEND-NO-TRIGGER")).isZero();

        // 2. Persisted override -> SALES_VP row. The body does not claim an override.
        facts.put("Q-AMEND-REV", true, false);
        EvaluateAndSubmitResponse first = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-REV", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Override revision 1"));
        assertThat(first.approvalRequired()).isTrue();
        assertThat(first.approvalTier()).isEqualTo("SALES_VP");
        assertThat(first.status()).isEqualTo(ApprovalStatus.PENDING);

        Map<String, Object> dbRow = jdbc.queryForMap(
                "SELECT approval_type, line_id, approval_tier, status, breach_types FROM approval_requests WHERE id = ?",
                first.approvalId());
        assertThat(dbRow.get("approval_type")).isEqualTo("CONTRACT_MODIFICATION");
        assertThat(dbRow.get("line_id")).isNull();
        assertThat(dbRow.get("approval_tier")).isEqualTo("SALES_VP");
        assertThat(dbRow.get("status")).isEqualTo("PENDING");
        assertThat(dbRow.get("breach_types")).isEqualTo("OVERRIDE");

        // 3. Approve revision 1 (in dev mode, CurrentActor.id() is the distinct service actor)
        long auditBeforeApprove = jdbc.queryForObject(
                "SELECT count(*) FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ?",
                Long.class, AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(first.approvalId()));
        AmendmentApprovalView approved = service.approve(first.approvalId(), "Approved rev 1");
        assertThat(approved.status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.approvalType()).isEqualTo(ApprovalType.CONTRACT_MODIFICATION);
        assertThat(approved.lineId()).isNull();

        // DRG-1036: Verify BC-20 audit entry persisted atomically with amendment approval
        long auditAfterApprove = jdbc.queryForObject(
                "SELECT count(*) FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ?",
                Long.class, AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(first.approvalId()));
        assertThat(auditAfterApprove - auditBeforeApprove).isEqualTo(1L);
        Map<String, Object> approveAudit = jdbc.queryForMap(
                "SELECT tenant_id, action, principal, details FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ? ORDER BY id DESC LIMIT 1",
                AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(first.approvalId()));
        assertThat(approveAudit.get("tenant_id")).isEqualTo(TENANT_A);
        assertThat(approveAudit.get("action")).isEqualTo(AmendmentApprovalService.AUDIT_ACTION_APPROVED);
        assertThat(approveAudit.get("principal")).isEqualTo(approved.approverId());
        assertThat(String.valueOf(approveAudit.get("details")))
                .contains("\"quoteId\":\"Q-AMEND-REV\"")
                .contains("\"approvalTier\":\"SALES_VP\"")
                .contains("\"comment\":\"Approved rev 1\"");

        // 4. Persisted backdating for revision 2 -> PENDING DEAL_DESK row
        facts.put("Q-AMEND-REV", false, true);
        EvaluateAndSubmitResponse second = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-REV", TENANT_A, sellerOid, "2", "USD",
                false, false, null, null, false, "Backdating revision 2"));
        assertThat(second.approvalRequired()).isTrue();
        assertThat(second.approvalTier()).isEqualTo("DEAL_DESK");
        assertThat(second.status()).isEqualTo(ApprovalStatus.PENDING);

        // 5. Revision 3 invalidates open PENDING rows -> revision 2 becomes SUPERSEDED, revision 1 stays APPROVED!
        SupersedePendingResponse superseded = service.supersedePendingOnRevision(TENANT_A, "Q-AMEND-REV", "rev-3");
        assertThat(superseded.supersededCount()).isEqualTo(1);
        assertThat(superseded.supersededIds()).containsExactly(second.approvalId());

        String rev1Status = jdbc.queryForObject(
                "SELECT status FROM approval_requests WHERE id = ?", String.class, first.approvalId());
        String rev2Status = jdbc.queryForObject(
                "SELECT status FROM approval_requests WHERE id = ?", String.class, second.approvalId());
        Long rev2SupersededBy = jdbc.queryForObject(
                "SELECT superseded_by FROM approval_requests WHERE id = ?", Long.class, second.approvalId());
        assertThat(rev1Status).isEqualTo("APPROVED");
        assertThat(rev2Status).isEqualTo("SUPERSEDED");
        assertThat(rev2SupersededBy).isNotNull();

        List<AmendmentApprovalView> listed = service.listByQuoteId("Q-AMEND-REV");
        assertThat(listed).hasSize(2);
        assertThat(listed).allMatch(v -> v.approvalType() == ApprovalType.CONTRACT_MODIFICATION && v.lineId() == null);

        // 6. DRG-1036: Rejecting a pending amendment approval also persists a tamper-evident BC-20 audit entry
        facts.put("Q-AMEND-REJECT", false, true);
        EvaluateAndSubmitResponse toReject = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-REJECT", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Backdating to reject"));
        long auditBeforeReject = jdbc.queryForObject(
                "SELECT count(*) FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ?",
                Long.class, AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(toReject.approvalId()));
        AmendmentApprovalView rejected = service.reject(toReject.approvalId(), "Missing CFO signoff", "Please revise");
        assertThat(rejected.status()).isEqualTo(ApprovalStatus.REJECTED);
        long auditAfterReject = jdbc.queryForObject(
                "SELECT count(*) FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ?",
                Long.class, AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(toReject.approvalId()));
        assertThat(auditAfterReject - auditBeforeReject).isEqualTo(1L);
        Map<String, Object> rejectAudit = jdbc.queryForMap(
                "SELECT tenant_id, action, principal, details FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ? ORDER BY id DESC LIMIT 1",
                AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(toReject.approvalId()));
        assertThat(rejectAudit.get("tenant_id")).isEqualTo(TENANT_A);
        assertThat(rejectAudit.get("action")).isEqualTo(AmendmentApprovalService.AUDIT_ACTION_REJECTED);
        assertThat(rejectAudit.get("principal")).isEqualTo(rejected.approverId());
        assertThat(String.valueOf(rejectAudit.get("details")))
                .contains("\"quoteId\":\"Q-AMEND-REJECT\"")
                .contains("\"approvalTier\":\"DEAL_DESK\"")
                .contains("\"rejectionReason\":\"Missing CFO signoff\"")
                .contains("\"comment\":\"Please revise\"");
        assertThat(auditTrailService.verifyChainIntegrity().intact()).isTrue();
    }

    static final class ScriptedAmendmentFacts implements AmendmentQuoteFactsSource {
        private final Map<String, AmendmentQuoteFacts> rows = new HashMap<>();

        void put(String quoteId, boolean override, boolean backdating) {
            rows.put(quoteId, new AmendmentQuoteFacts(
                    TENANT_A, "USD", "1", override, backdating, null, false, null));
        }

        @Override
        public Optional<AmendmentQuoteFacts> find(String quoteId) {
            return Optional.ofNullable(rows.get(quoteId));
        }
    }

    @org.springframework.boot.test.context.TestConfiguration
    static class FactsStub {
        @Bean
        @Primary
        ScriptedAmendmentFacts scriptedAmendmentQuoteFacts() {
            return new ScriptedAmendmentFacts();
        }
    }
}
