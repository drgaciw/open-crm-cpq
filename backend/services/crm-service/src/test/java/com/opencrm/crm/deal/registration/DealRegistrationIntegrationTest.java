package com.opencrm.crm.deal.registration;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.crm.BaseIntegrationTest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.ApproveRegistrationRequest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.DealRegistrationResponse;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.RegisterDealRequest;
import com.opencrm.crm.fields.FixtureTenants;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@Tag("docker")
@DisplayName("DRG-498 Deal Registration PostgreSQL 16 integration tests")
class DealRegistrationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private OrganizationRepository organizationRepository;
    @Autowired
    private DealRegistrationService service;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("register -> conflict detection -> approve emits DealRegistered & RegistrationApproved outbox rows and enforces tenant isolation")
    void endToEndRegistrationConflictApprovalOutboxAndTenantIsolation() throws Exception {
        Organization org = organizationRepository.saveAndFlush(Organization.builder().name("Acme Corp").build());
        signIn(FixtureTenants.A, "oid-partner-1");

        // (a) First registration on account -> SUBMITTED, conflictFlagged=false, DealRegistered outbox row
        DealRegistrationResponse first = service.registerDeal(new RegisterDealRequest(
                org.getId(), "partner-001", "Acme Platform Rollout", new BigDecimal("120000.00"), "USD"));
        assertThat(first.status()).isEqualTo(DealRegistrationStatus.SUBMITTED);
        assertThat(first.conflictFlagged()).isFalse();
        assertThat(first.conflictingRegistrationIds()).isEmpty();

        List<Map<String, Object>> firstOutbox = jdbc.queryForList(
                "SELECT aggregate_type, aggregate_id, topic, payload FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                first.id().toString(), EventContractRegistry.DEAL_REGISTERED_V1.topic());
        assertThat(firstOutbox).hasSize(1);
        assertThat(firstOutbox.get(0).get("aggregate_type")).isEqualTo("DealRegistration");
        assertThat(firstOutbox.get(0).get("payload").toString())
                .contains("\"partnerId\":\"partner-001\"")
                .contains("\"conflictFlagged\":false");

        // (b) Second registration on SAME account -> CONFLICT_FLAGGED with first.id() + DealRegistered outbox row
        signIn(FixtureTenants.A, "oid-partner-2");
        DealRegistrationResponse second = service.registerDeal(new RegisterDealRequest(
                org.getId(), "partner-002", "Acme Regional Add-On", new BigDecimal("85000.00"), "USD"));
        assertThat(second.status()).isEqualTo(DealRegistrationStatus.CONFLICT_FLAGGED);
        assertThat(second.conflictFlagged()).isTrue();
        assertThat(second.conflictingRegistrationIds()).containsExactly(first.id());

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                Integer.class, second.id().toString(), EventContractRegistry.DEAL_REGISTERED_V1.topic()))
                .isEqualTo(1);

        // (c) Approving CONFLICT_FLAGGED without notes -> 400 CONFLICT_NOTES_REQUIRED; with notes -> APPROVED + RegistrationApproved outbox row
        signIn(FixtureTenants.A, "oid-deal-desk");
        mockMvc.perform(post("/api/v1/deal-registrations/{id}/approve", second.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(DealRegistrationService.CONFLICT_NOTES_REQUIRED));

        DealRegistrationResponse approved = service.approveRegistration(
                second.id(), new ApproveRegistrationRequest("Separate division verified by channel desk"));
        assertThat(approved.status()).isEqualTo(DealRegistrationStatus.APPROVED);
        assertThat(approved.approvedBy()).isEqualTo("oid-deal-desk");
        assertThat(approved.decisionNotes()).isEqualTo("Separate division verified by channel desk");

        List<Map<String, Object>> approvedOutbox = jdbc.queryForList(
                "SELECT aggregate_type, payload FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                second.id().toString(), EventContractRegistry.REGISTRATION_APPROVED_V1.topic());
        assertThat(approvedOutbox).hasSize(1);
        assertThat(approvedOutbox.get(0).get("aggregate_type")).isEqualTo("DealRegistration");
        assertThat(approvedOutbox.get(0).get("payload").toString())
                .contains("\"approvedBy\":\"oid-deal-desk\"")
                .contains("Separate division verified by channel desk");

        // Re-approving finalized registration -> 409 INVALID_REGISTRATION_STATE
        mockMvc.perform(post("/api/v1/deal-registrations/{id}/approve", second.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"duplicate\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(DealRegistrationService.INVALID_REGISTRATION_STATE));

        // (d) Cross-tenant isolation: Tenant B receives 404 on Tenant A's registration and sees empty list
        signIn(FixtureTenants.B, "oid-tenant-b");
        mockMvc.perform(get("/api/v1/deal-registrations/{id}", first.id()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/deal-registrations/{id}/approve", first.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"hijack\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/deal-registrations/{id}/reject", first.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"hijack\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/deal-registrations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        // Tenant B registering on the same organization is isolated from Tenant A's rows (no cross-tenant conflict leak)
        DealRegistrationResponse tenantBReg = service.registerDeal(new RegisterDealRequest(
                org.getId(), "partner-b", "Tenant B Deal", new BigDecimal("40000.00"), "USD"));
        assertThat(tenantBReg.status()).isEqualTo(DealRegistrationStatus.SUBMITTED);
        assertThat(tenantBReg.conflictFlagged()).isFalse();
        assertThat(tenantBReg.conflictingRegistrationIds()).isEmpty();
    }

    @Test
    @DisplayName("V28 migrates, rolls back cleanly with ZERO CASCADE, and re-migrates cleanly on PostgreSQL 16")
    void flywayV28MigrateNonCascadeRollbackAndRemigrate() throws Exception {
        String migrationSql = readResource("db/migration/V28__deal_registrations.sql");
        String rollbackSql = readResource("db/rollback/V28__drop_deal_registrations.sql");
        assertThat(migrationSql).doesNotContainIgnoringCase("SET search_path");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).doesNotContainIgnoringCase("SET search_path");

        try (PostgreSQLContainer<?> isolatedDb = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("opencrm_v28")
                .withUsername("test")
                .withPassword("test")) {
            isolatedDb.start();
            String rawUrl = isolatedDb.getJdbcUrl();
            String jdbcUrlWithSchema = rawUrl + (rawUrl.contains("?") ? "&" : "?") + "currentSchema=crm";

            Flyway initialFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("28")
                    .load();
            initialFlyway.migrate();
            initialFlyway.validate();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "deal_registrations")).isTrue();
                assertThat(indexExists(conn, "idx_deal_registrations_tenant_account_status")).isTrue();
                assertThat(indexExists(conn, "idx_deal_registrations_tenant_status")).isTrue();
                assertThat(flywayVersionRecorded(conn, "28")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                assertThat(tableExists(conn, "deal_registrations")).isFalse();
                assertThat(indexExists(conn, "idx_deal_registrations_tenant_account_status")).isFalse();
                assertThat(indexExists(conn, "idx_deal_registrations_tenant_status")).isFalse();
                assertThat(flywayVersionRecorded(conn, "28")).isFalse();
                assertThat(tableExists(conn, "organizations")).isTrue();
            }

            Flyway remigrateFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("28")
                    .load();
            remigrateFlyway.migrate();
            remigrateFlyway.validate();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "deal_registrations")).isTrue();
                assertThat(indexExists(conn, "idx_deal_registrations_tenant_account_status")).isTrue();
                assertThat(indexExists(conn, "idx_deal_registrations_tenant_status")).isTrue();
                assertThat(flywayVersionRecorded(conn, "28")).isTrue();
            }
        }
    }

    private static boolean tableExists(Connection conn, String tableName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'crm' AND table_name = ?
                """)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static boolean indexExists(Connection conn, String indexName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM pg_indexes
                WHERE schemaname = 'crm' AND tablename = 'deal_registrations' AND indexname = ?
                """)) {
            ps.setString(1, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static boolean flywayVersionRecorded(Connection conn, String version) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM crm.flyway_schema_history WHERE version = ?")) {
            ps.setString(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = DealRegistrationIntegrationTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void signIn(String tenant, String oid) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(oid)
                .claim("oid", oid)
                .claim("scp", "user")
                .claim("tid", tenant)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
