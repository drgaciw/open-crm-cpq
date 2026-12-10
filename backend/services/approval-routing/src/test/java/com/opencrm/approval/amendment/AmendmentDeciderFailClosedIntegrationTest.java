package com.opencrm.approval.amendment;

import com.opencrm.approval.ApprovalRoutingApplication;
import com.opencrm.approval.config.ApprovalDeciderProperties;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1036 (C-4) end to end on PostgreSQL 16 in jwt mode: the decider allowlist is set the way an owner would set
 * it, through {@code OPENCRM_APPROVALS_DECIDERS_CLIENT_IDS}, to the quote-service client id only. The submitter
 * allowlist is left unset. Only quote-service's app-only {@code Internal.Invoke} token may approve or reject an
 * amendment; persons and other services are refused at the security chain. Each successful decision appends
 * exactly one BC-20 audit record (actor, decision, approval id, quote id, tenant); a refused decision appends none.
 */
/**
 * DRG-1036 (C-4) fail closed on PostgreSQL 16 in jwt mode: with the shipped defaults (no decider allowlist value,
 * no submitter allowlist value) every amendment decision is refused (403), even from quote-service's own
 * {@code Internal.Invoke} token, and no decision audit record is written.
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ApprovalRoutingApplication.class, properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.jev.enabled=false",
        "opencrm.jev.discount-tier-shadow.enabled=false"
})
@DisplayName("DRG-1036 amendment decider allowlist unset: every decision 403, no audit record (PG16, jwt)")
class AmendmentDeciderFailClosedIntegrationTest {

    private static final String BASE = AmendmentApprovalController.PATH;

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
    private ApprovalDeciderProperties deciderProperties;

    private MockMvc mvc;

    @BeforeEach
    void securedMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("shipped default leaves the decider allowlist empty")
    void defaultDeciderAllowlistIsEmpty() {
        assertThat(deciderProperties.getClientIds()).filteredOn(id -> id != null && !id.isBlank()).isEmpty();
    }

    @Test
    @DisplayName("allowlist unset: quote-service, other services and persons all get 403 on approve and reject; no audit")
    void everyDecisionIsRefusedAndWritesNoAudit() throws Exception {
        ApprovalRequest pending = seedPending();
        String approver = TestTokens.oidOf("vp-approver");
        String[] bearers = {
                TestTokens.service("quote-service", "Internal.Invoke").bearer(),
                TestTokens.service("pricing-service", "Internal.Invoke").bearer(),
                TestTokens.user("vp", "SalesVP").bearer(),
                TestTokens.user("admin", "Admin").bearer()
        };
        for (String bearer : bearers) {
            mvc.perform(post(BASE + "/{id}/approve", pending.getId()).param("actingUserId", approver)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"ok\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/{id}/reject", pending.getId()).param("actingUserId", approver)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"no\"}"))
                    .andExpect(status().isForbidden());
        }

        assertThat(repository.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM audit_entries WHERE aggregate_type = ? AND aggregate_id = ?",
                Long.class, AmendmentApprovalService.AUDIT_AGGREGATE_TYPE, String.valueOf(pending.getId())))
                .isZero();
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
}
