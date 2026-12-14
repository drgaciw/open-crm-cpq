package com.opencrm.contract.migrationphase;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 22 W22.3 DRG-598 PostgreSQL 16 integration proof:
 * verifies all 3 {@code drg-598-*.json} fixture scenarios ({@code AC-598-1} nearest-end-dates-first,
 * {@code AC-598-2} 409 {@code MANIFEST_UNAPPROVED}, {@code AC-598-3} unmigrated stays {@code CURRENT}),
 * cross-tenant isolation, and exact zero writes to {@code contracts}, {@code subscriptions},
 * {@code amendment_documents}, {@code outbox_events}, and {@code audit_entries}.
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"
})
@DisplayName("Wave 22 W22.3 DRG-598 PostgreSQL 16 migration phase manifest fixtures, tenant isolation, and zero-write IT")
class MigrationPhaseManifestIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    @Test
    @DisplayName("AC-598-1/2/3 fixtures, tenant isolation, and zero-write invariance on PostgreSQL 16")
    void drg598FixturesTenantIsolationAndZeroWrites() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();

        // Seed AC-598-1 subscriptions in tenantA (deliberately inserted out of end_date order)
        Long subB = insertSubscription(tenantA, UUID.randomUUID().toString(),
                LocalDate.of(2026, 6, 1), LocalDate.of(2027, 6, 1), false);
        Long subC = insertSubscription(tenantA, UUID.randomUUID().toString(),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 15), false);
        Long subA = insertSubscription(tenantA, UUID.randomUUID().toString(),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 1), false);

        // Seed ineligible rows in tenantA (non-UUID customer, inverted dates, soft-deleted) — must never appear
        insertSubscription(tenantA, "NOT-A-UUID-CUSTOMER",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 10), false);
        insertSubscription(tenantA, UUID.randomUUID().toString(),
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 11, 10), false);
        insertSubscription(tenantA, UUID.randomUUID().toString(),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 10), true);

        // Seed foreign-tenant subscription in tenantB — must never leak to tenantA
        Long subForeign = insertSubscription(tenantB, UUID.randomUUID().toString(),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 5), false);

        // Snapshot counts before read-only DRG-598 operations (never DELETE FROM audit_entries!)
        long contractsBefore = countTable("contracts");
        long subscriptionsBefore = countTable("subscriptions");
        long amendmentsBefore = countTable("amendment_documents");
        long outboxBefore = countTable("outbox_events");
        long auditBefore = countTable("audit_entries");

        String adminA = TestTokens.user("admin-a", "Admin").tenant(tenantA.toString()).bearer();

        // AC-598-1: nearest-end-dates-first ordering inside [2026-10-02, 2026-12-31] -> [subA, subC], excluded [subB]
        mockMvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"executionDate":"2026-10-02","windowEndDate":"2026-12-31"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.manifestSubscriptionIds[0]").value(subA))
                .andExpect(jsonPath("$.data.manifestSubscriptionIds[1]").value(subC))
                .andExpect(jsonPath("$.data.manifestSubscriptionIds.length()").value(2))
                .andExpect(jsonPath("$.data.excludedSubscriptionIds[0]").value(subB))
                .andExpect(jsonPath("$.data.excludedSubscriptionIds.length()").value(1))
                .andExpect(jsonPath("$.data.backfillInvoked").value(false))
                .andExpect(jsonPath("$.data.headerWritten").value(false))
                .andExpect(jsonPath("$.data.oq11FlagChanged").value(false))
                .andExpect(jsonPath("$.data.s7HeadersOnly").value(true))
                .andExpect(jsonPath("$.data.syntheticHistoryIncluded").value(false));

        // AC-598-2: unapproved expansion manifest with placeholder "___ (drg, time)" -> 409 MANIFEST_UNAPPROVED
        mockMvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/validate-expansion")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerApprovalActor": "___ (drg, time)",
                                  "ownerApprovalTimestamp": "2026-12-08T20:05:00Z",
                                  "restorePointId": "rp-20261208",
                                  "dryRunVerified": true,
                                  "candidateSubscriptionIds": [%d],
                                  "filter": {"segment": "enterprise"}
                                }
                                """.formatted(subB)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MANIFEST_UNAPPROVED"));

        // Approved expansion with all 4 preconditions + manifest-carried segment filter -> 200 read-only validation
        mockMvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/validate-expansion")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerApprovalActor": "drg",
                                  "ownerApprovalTimestamp": "2026-12-08T20:05:00Z",
                                  "restorePointId": "rp-20261208",
                                  "dryRunVerified": true,
                                  "candidateSubscriptionIds": [%d],
                                  "filter": {"segment": "enterprise"},
                                  "subscriptionMetadata": {
                                    "%d": {"segment": "enterprise", "region": "NA", "productLine": "core"}
                                  }
                                }
                                """.formatted(subB, subB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expansionValidated").value(true))
                .andExpect(jsonPath("$.data.expansionApplied").value(false))
                .andExpect(jsonPath("$.data.backfillInvoked").value(false))
                .andExpect(jsonPath("$.data.headerWritten").value(false))
                .andExpect(jsonPath("$.data.matchedSubscriptionIds[0]").value(subB));

        // AC-598-3: unmigrated subscription stays on CURRENT acceptance path
        mockMvc.perform(get(MigrationPhaseManifestController.BASE_PATH + "/coexistence/" + subB)
                        .header(HttpHeaders.AUTHORIZATION, adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscriptionId").value(subB))
                .andExpect(jsonPath("$.data.contractId").isEmpty())
                .andExpect(jsonPath("$.data.headerWritten").value(false))
                .andExpect(jsonPath("$.data.oq11FlagChanged").value(false))
                .andExpect(jsonPath("$.data.acceptancePath").value("CURRENT"));

        // Cross-tenant coexistence check -> 404
        mockMvc.perform(get(MigrationPhaseManifestController.BASE_PATH + "/coexistence/" + subForeign)
                        .header(HttpHeaders.AUTHORIZATION, adminA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SUBSCRIPTION_NOT_FOUND"));

        // DRG-1015: bare expansionApproved=true without trusted approvalEvidence fails closed 409 MANIFEST_UNAPPROVED
        mockMvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "executionDate": "2026-10-02",
                                  "windowEndDate": "2027-06-30",
                                  "expansionApproved": true
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MANIFEST_UNAPPROVED"));

        // DRG-1015: forged audit:<missing-uuid> reference fails closed 409 MANIFEST_UNAPPROVED
        mockMvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "executionDate": "2026-10-02",
                                  "windowEndDate": "2027-06-30",
                                  "expansionApproved": true,
                                  "approvalEvidence": {
                                    "ownerApprovalActor": "drg",
                                    "ownerApprovalTimestamp": "2026-12-08T20:05:00Z",
                                    "restorePointId": "rp-20261208",
                                    "dryRunVerified": true,
                                    "approvalReference": "audit:%s"
                                  }
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MANIFEST_UNAPPROVED"));

        // DRG-1015: trusted approvalEvidence allows expanded read-only preview with zero writes
        mockMvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "executionDate": "2026-10-02",
                                  "windowEndDate": "2027-06-30",
                                  "expansionApproved": true,
                                  "approvalEvidence": {
                                    "ownerApprovalActor": "drg",
                                    "ownerApprovalTimestamp": "2026-12-08T20:05:00Z",
                                    "restorePointId": "rp-20261208",
                                    "dryRunVerified": true,
                                    "approvalReference": "CHG-598-EXPANSION-APPROVED"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.manifestSubscriptionIds.length()").value(3))
                .andExpect(jsonPath("$.data.backfillInvoked").value(false))
                .andExpect(jsonPath("$.data.headerWritten").value(false));

        // Exact zero-write invariance across all 5 tables
        assertThat(countTable("contracts")).isEqualTo(contractsBefore);
        assertThat(countTable("subscriptions")).isEqualTo(subscriptionsBefore);
        assertThat(countTable("amendment_documents")).isEqualTo(amendmentsBefore);
        assertThat(countTable("outbox_events")).isEqualTo(outboxBefore);
        assertThat(countTable("audit_entries")).isEqualTo(auditBefore);
    }

    private Long insertSubscription(UUID tenantId, String customerId, LocalDate startDate,
                                    LocalDate endDate, boolean deleted) {
        String uuid = UUID.randomUUID().toString();
        return jdbcTemplate.queryForObject("""
                INSERT INTO subscriptions (
                    uuid, subscription_number, customer_id, quote_id, status, plan_name,
                    start_date, end_date, currency_code, tenant_id, is_deleted, created_by
                ) VALUES (
                    ?, ?, ?, ?, 'ACTIVE', 'Enterprise Plan',
                    ?, ?, 'USD', ?, ?, 'test-seed-598'
                ) RETURNING id
                """, Long.class, uuid, "SUB-598-" + uuid.substring(0, 8), customerId,
                "Q-598-" + uuid.substring(0, 8), startDate, endDate, tenantId, deleted);
    }

    private long countTable(String table) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return count == null ? 0L : count;
    }
}
