package com.opencrm.approval.amendment;

import com.opencrm.approval.ApprovalRoutingApplication;
import com.opencrm.approval.config.ApprovalDeciderProperties;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1036 (C-4) end to end on PostgreSQL 16 in jwt mode: the decider allowlist is set the way an owner would set
 * it, through {@code OPENCRM_APPROVALS_DECIDERS_CLIENT_IDS}, to the quote-service client id only. The submitter
 * allowlist is left unset. Only quote-service's app-only {@code Internal.Invoke} token may approve or reject an
 * amendment; persons and other services are refused at the security chain. Each successful decision appends
 * exactly one BC-20 audit record (actor, decision, approval id, quote id, tenant); a refused decision appends none.
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ApprovalRoutingApplication.class, properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.jev.enabled=false",
        "opencrm.jev.discount-tier-shadow.enabled=false",
        "OPENCRM_APPROVALS_DECIDERS_CLIENT_IDS=" + AmendmentDeciderAllowlistIntegrationTest.QUOTE_SERVICE
})
@DisplayName("DRG-1036 amendment decider allowlist pinned to quote-service + decision audit record (PG16, jwt)")
class AmendmentDeciderAllowlistIntegrationTest {

    static final String QUOTE_SERVICE = "quote-service";
    private static final String BASE = AmendmentApprovalController.PATH;
    private static final String INTERNAL_INVOKE = "Internal.Invoke";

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
    private WebApplicationContext context;
    @Autowired
    private ApprovalRequestRepository repository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AuditTrailService auditTrailService;
    @Autowired
    private ApprovalDeciderProperties deciderProperties;

    private MockMvc mvc;

    @BeforeEach
    void securedMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("OPENCRM_APPROVALS_DECIDERS_CLIENT_IDS binds the decider allowlist to exactly the quote-service client id")
    void envVariableBindsThePinnedDecider() {
        assertThat(deciderProperties.getClientIds()).containsExactly(QUOTE_SERVICE);
    }

    @Test
    @DisplayName("quote-service approve: 200 and exactly one audit record with actor, decision, approval id, quote id, tenant")
    void quoteServiceApproveWritesExactlyOneAuditRecord() throws Exception {
        ApprovalRequest pending = seedPending();
        String approver = TestTokens.oidOf("vp-approver");

        mvc.perform(post(BASE + "/{id}/approve", pending.getId())
                        .param("actingUserId", approver)
                        .header(HttpHeaders.AUTHORIZATION, quoteServiceToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"approved by VP\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(auditCount(pending)).isEqualTo(1L);
        Map<String, Object> audit = auditRow(pending);
        assertThat(audit.get("tenant_id")).isEqualTo(TestTokens.TENANT);
        assertThat(audit.get("aggregate_type")).isEqualTo(AmendmentApprovalService.AUDIT_AGGREGATE_TYPE);
        assertThat(audit.get("aggregate_id")).isEqualTo(String.valueOf(pending.getId()));
        assertThat(audit.get("principal")).isEqualTo(approver);
        assertThat(audit.get("action")).isEqualTo(AmendmentApprovalService.AUDIT_ACTION_APPROVED);
        assertThat(String.valueOf(audit.get("details")))
                .contains("\"quoteId\":\"" + pending.getQuoteId() + "\"")
                .contains("\"serviceClientId\":\"" + QUOTE_SERVICE + "\"")
                .contains("\"deciderId\":\"" + approver + "\"");
        assertThat(auditTrailService.verifyChainIntegrity().intact()).isTrue();
    }

    @Test
    @DisplayName("quote-service reject: 200 and exactly one audit record with the rejection decision")
    void quoteServiceRejectWritesExactlyOneAuditRecord() throws Exception {
        ApprovalRequest pending = seedPending();
        String approver = TestTokens.oidOf("dd-approver");

        mvc.perform(post(BASE + "/{id}/reject", pending.getId())
                        .param("actingUserId", approver)
                        .header(HttpHeaders.AUTHORIZATION, quoteServiceToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"discount too deep\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));

        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(auditCount(pending)).isEqualTo(1L);
        Map<String, Object> audit = auditRow(pending);
        assertThat(audit.get("tenant_id")).isEqualTo(TestTokens.TENANT);
        assertThat(audit.get("principal")).isEqualTo(approver);
        assertThat(audit.get("action")).isEqualTo(AmendmentApprovalService.AUDIT_ACTION_REJECTED);
        assertThat(String.valueOf(audit.get("details")))
                .contains("\"quoteId\":\"" + pending.getQuoteId() + "\"")
                .contains("\"rejectionReason\":\"discount too deep\"");
    }

    @Test
    @DisplayName("a service not on the decider allowlist is refused (403) and writes no audit record")
    void nonAllowlistedServiceIsRefusedAndWritesNoAudit() throws Exception {
        ApprovalRequest pending = seedPending();
        String approver = TestTokens.oidOf("vp-approver");
        for (String other : new String[]{"pricing-service", "contract-asset-management", "quote-service-evil"}) {
            String bearer = TestTokens.service(other, INTERNAL_INVOKE).bearer();
            mvc.perform(post(BASE + "/{id}/approve", pending.getId()).param("actingUserId", approver)
                            .header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/{id}/reject", pending.getId()).param("actingUserId", approver)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"no\"}"))
                    .andExpect(status().isForbidden());
        }
        // quote-service itself without the Internal.Invoke app role is refused too.
        mvc.perform(post(BASE + "/{id}/approve", pending.getId()).param("actingUserId", approver)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service(QUOTE_SERVICE).bearer()))
                .andExpect(status().isForbidden());

        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.PENDING);
        assertThat(auditCount(pending)).isZero();
    }

    @Test
    @DisplayName("user tokens sent directly to approval-routing are refused (403), whatever the role, and write no audit record")
    void userTokensDirectlyToApprovalRoutingAreRefused() throws Exception {
        ApprovalRequest pending = seedPending();
        for (String role : new String[]{"SalesVP", "DealDesk", "CFO", "Admin", INTERNAL_INVOKE}) {
            String bearer = TestTokens.user("person-" + role, role).bearer();
            mvc.perform(post(BASE + "/{id}/approve", pending.getId())
                            .header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/{id}/reject", pending.getId())
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"no\"}"))
                    .andExpect(status().isForbidden());
        }
        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.PENDING);
        assertThat(auditCount(pending)).isZero();
    }

    @Test
    @DisplayName("a decision refused by the service (self-approval) writes no audit record")
    void refusedSelfDecisionWritesNoAudit() throws Exception {
        ApprovalRequest pending = seedPending();
        mvc.perform(post(BASE + "/{id}/approve", pending.getId())
                        .param("actingUserId", pending.getRequesterId())
                        .header(HttpHeaders.AUTHORIZATION, quoteServiceToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(AmendmentApprovalService.SELF_APPROVAL_FORBIDDEN));

        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.PENDING);
        assertThat(auditCount(pending)).isZero();
    }

    private static String quoteServiceToken() {
        return TestTokens.service(QUOTE_SERVICE, INTERNAL_INVOKE).bearer();
    }

    private ApprovalRequest seedPending() {
        String quoteId = "Q-C4-" + UUID.randomUUID().toString().substring(0, 8);
        return repository.saveAndFlush(ApprovalRequest.builder()
                .quoteId(quoteId)
                .tenantId(TestTokens.TENANT)
                .lineId(null)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_SALES_VP)
                .breachTypes(AmendmentApprovalService.BREACH_OVERRIDE)
                .quoteVersion("1")
                .currencyCode("USD")
                .requesterId(TestTokens.oidOf("seller-" + quoteId))
                .reason("Amendment commercial approval required (OVERRIDE)")
                .submittedAt(Instant.now())
                .build());
    }

    private ApprovalStatus statusOf(ApprovalRequest row) {
        return repository.findById(row.getId()).orElseThrow().getStatus();
    }

    private long auditCount(ApprovalRequest row) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ?",
                Long.class, AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(row.getId()));
    }

    private Map<String, Object> auditRow(ApprovalRequest row) {
        return jdbc.queryForMap(
                "SELECT tenant_id, aggregate_type, aggregate_id, principal, action, details FROM audit_entries"
                        + " WHERE aggregate_type = ? AND aggregate_id = ?",
                AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(row.getId()));
    }
}
