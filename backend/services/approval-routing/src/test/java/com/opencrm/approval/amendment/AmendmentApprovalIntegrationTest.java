package com.opencrm.approval.amendment;

import com.opencrm.approval.ApprovalRoutingApplication;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.AmendmentApprovalView;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.test.TestCallers;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Autowired
    private PlatformTransactionManager transactionManager;

    private static final ObjectMapper JSON = new ObjectMapper();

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

        // DRG-1000: Verify ApprovalGranted outbox row AND approval_timeline_entries row persisted atomically
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE topic = ? AND aggregate_id = ?",
                Integer.class, EventContractRegistry.APPROVAL_GRANTED_V1.topic(), "Q-AMEND-REV"))
                .isEqualTo(1);
        Map<String, Object> grantedTimeline = jdbc.queryForMap(
                "SELECT entry_kind, quote_id, quote_version, actor_id, to_tier FROM approval_timeline_entries WHERE approval_request_id = ?",
                first.approvalId());
        assertThat(grantedTimeline.get("entry_kind")).isEqualTo("GRANTED");
        assertThat(grantedTimeline.get("quote_id")).isEqualTo("Q-AMEND-REV");
        assertThat(grantedTimeline.get("quote_version")).isEqualTo(1L);
        assertThat(grantedTimeline.get("actor_id")).isEqualTo(approved.approverId());
        assertThat(grantedTimeline.get("to_tier")).isEqualTo("SALES_VP");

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

        // DRG-1000: Verify BOTH rejection outbox rows AND approval_timeline_entries row persisted atomically
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE topic = ? AND aggregate_id = ?",
                Integer.class, EventContractRegistry.QUOTE_APPROVAL_REJECTED_V1.topic(), "Q-AMEND-REJECT"))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE topic = ? AND aggregate_id = ?",
                Integer.class, EventContractRegistry.APPROVAL_REJECTED_V1.topic(), "Q-AMEND-REJECT"))
                .isEqualTo(1);
        Map<String, Object> rejectedTimeline = jdbc.queryForMap(
                "SELECT entry_kind, quote_id, quote_version, actor_id, to_tier FROM approval_timeline_entries WHERE approval_request_id = ?",
                toReject.approvalId());
        assertThat(rejectedTimeline.get("entry_kind")).isEqualTo("REJECTED");
        assertThat(rejectedTimeline.get("quote_id")).isEqualTo("Q-AMEND-REJECT");
        assertThat(rejectedTimeline.get("quote_version")).isEqualTo(1L);
        assertThat(rejectedTimeline.get("actor_id")).isEqualTo(rejected.approverId());
        assertThat(rejectedTimeline.get("to_tier")).isEqualTo("DEAL_DESK");

        assertThat(auditTrailService.verifyChainIntegrity().intact()).isTrue();
    }

    @Test
    @DisplayName("DRG-1009: stamps accountId on amendment rows and returns identical 404 for cross-account and missing-account rows")
    void amendmentAccountIdStampingAndIdentical404() {
        String sellerOid = TestTokens.oidOf("seller-acct");
        facts.put("Q-AMEND-ACCT-A", true, false, "acct-a");
        facts.put("Q-AMEND-ACCT-B", true, false, "acct-b");
        facts.put("Q-AMEND-ACCT-NULL", true, false, null);

        EvaluateAndSubmitResponse rowA = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-ACCT-A", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Acct A override"));
        EvaluateAndSubmitResponse rowB = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-ACCT-B", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Acct B override"));
        EvaluateAndSubmitResponse rowNull = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-ACCT-NULL", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Null acct override"));

        assertThat(jdbc.queryForObject("SELECT account_id FROM approval_requests WHERE id = ?", String.class, rowA.approvalId()))
                .isEqualTo("acct-a");
        assertThat(jdbc.queryForObject("SELECT account_id FROM approval_requests WHERE id = ?", String.class, rowB.approvalId()))
                .isEqualTo("acct-b");
        assertThat(jdbc.queryForObject("SELECT account_id FROM approval_requests WHERE id = ?", String.class, rowNull.approvalId()))
                .isNull();

        TestCallers.signInUserInTenant("vp-acct-a", TENANT_A, "acct-a", "SalesVP");
        try {
            assertThat(service.listByQuoteId("Q-AMEND-ACCT-A"))
                    .extracting(AmendmentApprovalView::id)
                    .containsExactly(rowA.approvalId());
            assertThat(service.listByQuoteId("Q-AMEND-ACCT-B")).isEmpty();
            assertThat(service.listByQuoteId("Q-AMEND-ACCT-NULL")).isEmpty();

            assertNotFound(() -> service.approve(rowB.approvalId(), "ok"));
            assertNotFound(() -> service.approve(rowNull.approvalId(), "ok"));
            assertNotFound(() -> service.approve(888_888L, "ok"));
            assertNotFound(() -> service.reject(rowB.approvalId(), "no", null));
            assertNotFound(() -> service.reject(rowNull.approvalId(), "no", null));
            assertNotFound(() -> service.reject(888_888L, "no", null));

            AmendmentApprovalView granted = service.approve(rowA.approvalId(), "Approved for acct-a");
            assertThat(granted.status()).isEqualTo(ApprovalStatus.APPROVED);
        } finally {
            TestCallers.clear();
        }
    }

    @Test
    @DisplayName("DRG-1000: approve writes one GRANTED history row and exactly one ApprovalGranted outbox row carrying approver, decision, request, quote and tenant")
    void approvePublishesExactlyOneGrantedOutboxRowWithPayloadAndHistory() throws Exception {
        String sellerOid = TestTokens.oidOf("seller-evt-approve");
        facts.put("Q-AMEND-EVT-APPROVE", false, true);
        EvaluateAndSubmitResponse submitted = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-EVT-APPROVE", TENANT_A, sellerOid, "4", "USD",
                false, false, null, null, false, "Backdating to approve"));
        assertThat(outboxCount("Q-AMEND-EVT-APPROVE")).isZero();

        AmendmentApprovalView approved = service.approve(submitted.approvalId(), "Released by deal desk");
        assertThat(approved.status()).isEqualTo(ApprovalStatus.APPROVED);

        // Exactly one outbox row for this quote, and it is the granted contract (no rejection rows).
        assertThat(outboxCount("Q-AMEND-EVT-APPROVE")).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT aggregate_type, aggregate_id, topic, event_version, payload FROM outbox_events WHERE aggregate_id = ?",
                "Q-AMEND-EVT-APPROVE");
        assertThat(row.get("aggregate_type")).isEqualTo("ApprovalRequest");
        assertThat(row.get("topic")).isEqualTo(EventContractRegistry.APPROVAL_GRANTED_V1.topic());
        assertThat(row.get("event_version")).isEqualTo(EventContractRegistry.APPROVAL_GRANTED_V1.eventVersion());

        JsonNode payload = JSON.readTree(String.valueOf(row.get("payload")));
        assertThat(payload.path("approvalId").asLong()).isEqualTo(submitted.approvalId());
        assertThat(payload.path("quoteId").asText()).isEqualTo("Q-AMEND-EVT-APPROVE");
        assertThat(payload.path("approverId").asText()).isEqualTo(approved.approverId()).isNotBlank();
        assertThat(payload.path("approvalTier").asText()).isEqualTo("DEAL_DESK");
        assertThat(payload.path("comment").asText()).isEqualTo("Released by deal desk");
        assertThat(payload.hasNonNull("decidedAt")).isTrue();
        // Tenant: the event's approvalId resolves to this tenant's CONTRACT_MODIFICATION request.
        assertThat(requestTenant(payload.path("approvalId").asLong())).isEqualTo(TENANT_A);

        List<Map<String, Object>> history = timeline(submitted.approvalId());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("entry_kind")).isEqualTo("GRANTED");
        assertThat(history.get(0).get("actor_id")).isEqualTo(approved.approverId());
        // The persisted quote's version ("1" in the scripted facts) wins over the request's "4".
        assertThat(history.get(0).get("quote_version")).isEqualTo(1L);
    }

    @Test
    @DisplayName("DRG-1000: reject writes one REJECTED history row and one row per rejection contract carrying approver, decision, request, quote and tenant")
    void rejectPublishesRejectionOutboxRowsWithPayloadAndHistory() throws Exception {
        String sellerOid = TestTokens.oidOf("seller-evt-reject");
        facts.put("Q-AMEND-EVT-REJECT", true, false);
        EvaluateAndSubmitResponse submitted = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-EVT-REJECT", TENANT_A, sellerOid, "2", "USD",
                false, false, null, null, false, "Override to reject"));

        AmendmentApprovalView rejected = service.reject(submitted.approvalId(), "Margin too thin", "Revise pricing");
        assertThat(rejected.status()).isEqualTo(ApprovalStatus.REJECTED);

        assertThat(outboxCount("Q-AMEND-EVT-REJECT")).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                Integer.class, "Q-AMEND-EVT-REJECT", EventContractRegistry.APPROVAL_GRANTED_V1.topic())).isZero();

        String routingPayload = jdbc.queryForObject(
                "SELECT payload FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                String.class, "Q-AMEND-EVT-REJECT", EventContractRegistry.APPROVAL_REJECTED_V1.topic());
        JsonNode payload = JSON.readTree(routingPayload);
        assertThat(payload.path("approvalId").asLong()).isEqualTo(submitted.approvalId());
        assertThat(payload.path("quoteId").asText()).isEqualTo("Q-AMEND-EVT-REJECT");
        assertThat(payload.path("approverId").asText()).isEqualTo(rejected.approverId()).isNotBlank();
        assertThat(payload.path("approvalTier").asText()).isEqualTo("SALES_VP");
        assertThat(payload.path("comment").asText()).isEqualTo("Revise pricing");
        assertThat(payload.hasNonNull("rejectedAt")).isTrue();
        assertThat(requestTenant(payload.path("approvalId").asLong())).isEqualTo(TENANT_A);

        String quotePayload = jdbc.queryForObject(
                "SELECT payload FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                String.class, "Q-AMEND-EVT-REJECT", EventContractRegistry.QUOTE_APPROVAL_REJECTED_V1.topic());
        assertThat(quotePayload).contains("Q-AMEND-EVT-REJECT").contains("Margin too thin");

        List<Map<String, Object>> history = timeline(submitted.approvalId());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("entry_kind")).isEqualTo("REJECTED");
        assertThat(history.get(0).get("actor_id")).isEqualTo(rejected.approverId());
    }

    @Test
    @DisplayName("DRG-1000: a refused decision (self-approval 403, already decided) writes no outbox or history rows")
    void refusedDecisionsWriteNothing() {
        String sellerOid = TestTokens.oidOf("seller-evt-self");
        facts.put("Q-AMEND-EVT-SELF", true, false);
        EvaluateAndSubmitResponse submitted = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-EVT-SELF", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Self decision attempt"));

        // The requester, holding a tier that could otherwise decide, may neither approve nor reject.
        TestCallers.signInUserInTenant("seller-evt-self", TENANT_A, null, "SalesVP");
        try {
            assertSelfDecisionForbidden(() -> service.approve(submitted.approvalId(), "mine"));
            assertSelfDecisionForbidden(() -> service.reject(submitted.approvalId(), "mine", null));
        } finally {
            TestCallers.clear();
        }
        assertThat(outboxCount("Q-AMEND-EVT-SELF")).isZero();
        assertThat(timeline(submitted.approvalId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM approval_requests WHERE id = ?",
                String.class, submitted.approvalId())).isEqualTo("PENDING");

        // A legitimate approval publishes once; deciding it again is refused and adds nothing.
        service.approve(submitted.approvalId(), "Released");
        assertThat(outboxCount("Q-AMEND-EVT-SELF")).isEqualTo(1);
        assertThat(timeline(submitted.approvalId())).hasSize(1);

        assertThatThrownBy(() -> service.approve(submitted.approvalId(), "again"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.reject(submitted.approvalId(), "too late", null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(outboxCount("Q-AMEND-EVT-SELF")).isEqualTo(1);
        assertThat(timeline(submitted.approvalId())).hasSize(1);
    }

    @Test
    @DisplayName("DRG-1000: a decision rolled back with its transaction leaves no outbox row, no history row and the request PENDING")
    void rolledBackDecisionLeavesNoOutboxOrHistory() {
        String sellerOid = TestTokens.oidOf("seller-evt-rollback");
        facts.put("Q-AMEND-EVT-ROLLBACK", false, true);
        EvaluateAndSubmitResponse submitted = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-EVT-ROLLBACK", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Rollback approve"));
        facts.put("Q-AMEND-EVT-ROLLBACK-R", false, true);
        EvaluateAndSubmitResponse submittedReject = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-AMEND-EVT-ROLLBACK-R", TENANT_A, sellerOid, "1", "USD",
                false, false, null, null, false, "Rollback reject"));

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            service.approve(submitted.approvalId(), "will roll back");
            service.reject(submittedReject.approvalId(), "will roll back", null);
            status.setRollbackOnly();
        });

        assertThat(outboxCount("Q-AMEND-EVT-ROLLBACK")).isZero();
        assertThat(outboxCount("Q-AMEND-EVT-ROLLBACK-R")).isZero();
        assertThat(timeline(submitted.approvalId())).isEmpty();
        assertThat(timeline(submittedReject.approvalId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM approval_requests WHERE id = ?",
                String.class, submitted.approvalId())).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT status FROM approval_requests WHERE id = ?",
                String.class, submittedReject.approvalId())).isEqualTo("PENDING");
    }

    private int outboxCount(String quoteId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class, quoteId);
    }

    private List<Map<String, Object>> timeline(Long approvalId) {
        return jdbc.queryForList(
                "SELECT entry_kind, quote_id, quote_version, actor_id, to_tier FROM approval_timeline_entries "
                        + "WHERE approval_request_id = ? ORDER BY id",
                approvalId);
    }

    private String requestTenant(long approvalId) {
        return jdbc.queryForObject(
                "SELECT tenant_id FROM approval_requests WHERE id = ? AND approval_type = 'CONTRACT_MODIFICATION'",
                String.class, approvalId);
    }

    private static void assertSelfDecisionForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentApprovalService.SELF_APPROVAL_FORBIDDEN);
                });
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(ex -> {
                    ResourceNotFoundException nf = (ResourceNotFoundException) ex;
                    assertThat(nf.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(nf.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
                });
    }

    static final class ScriptedAmendmentFacts implements AmendmentQuoteFactsSource {
        private final Map<String, AmendmentQuoteFacts> rows = new HashMap<>();

        void put(String quoteId, boolean override, boolean backdating) {
            put(quoteId, override, backdating, null);
        }

        void put(String quoteId, boolean override, boolean backdating, String accountId) {
            rows.put(quoteId, new AmendmentQuoteFacts(
                    TENANT_A, "USD", "1", override, backdating, null, false, null, accountId));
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
