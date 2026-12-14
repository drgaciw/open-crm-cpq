package com.opencrm.crm.partner;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.BaseIntegrationTest;
import com.opencrm.crm.fields.FixtureTenants;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.partner.PartnerOnboardingDtos.AssignPartnerScopeRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.OnboardPartnerRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.UpdatePartnerStatusRequest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@Tag("docker")
@DisplayName("DRG-496 Partner Onboarding & Scoping PostgreSQL 16 integration tests")
class PartnerOnboardingIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private OrganizationRepository organizationRepository;
    @Autowired
    private PartnerOnboardingService service;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("onboardPartner -> PartnerOnboarded outbox row -> strict account & price list scoping -> tenant isolation")
    void endToEndPartnerOnboardingOutboxScopingAndTenantIsolation() throws Exception {
        Organization partnerOrg = organizationRepository.saveAndFlush(Organization.builder().name("Channel Partner LLC").build());
        Organization scopedCustomer = organizationRepository.saveAndFlush(Organization.builder().name("Scoped Customer Inc").build());
        Organization unscopedCustomer = organizationRepository.saveAndFlush(Organization.builder().name("Unscoped Direct Corp").build());

        signIn(FixtureTenants.A, "oid-admin-1");
        PartnerAccountResponse partner = service.onboardPartner(new OnboardPartnerRequest(
                partnerOrg.getId(),
                "Channel Partner LLC",
                "GOLD",
                PartnerStatus.ACTIVE,
                "pb-partner-gold",
                "PARTNER_QUOTER",
                List.of(new AssignPartnerScopeRequest(scopedCustomer.getId(), "pl-scoped-1"))));

        assertThat(partner.status()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(partner.scopes()).hasSize(1);
        assertThat(partner.scopes().getFirst().customerOrganizationId()).isEqualTo(scopedCustomer.getId());

        List<Map<String, Object>> outboxRows = jdbc.queryForList(
                "SELECT aggregate_type, aggregate_id, topic, event_type, payload FROM outbox_events WHERE aggregate_id = ? AND topic = ?",
                partner.id().toString(), PartnerOnboardingEventPublisher.PARTNER_ONBOARDED_TOPIC);
        assertThat(outboxRows).hasSize(1);
        assertThat(outboxRows.getFirst().get("aggregate_type")).isEqualTo("PartnerAccount");
        assertThat(outboxRows.getFirst().get("payload").toString())
                .contains("\"partnerName\":\"Channel Partner LLC\"")
                .contains("\"assignedPricebookId\":\"pb-partner-gold\"");

        // Partner can access scoped customer and assigned pricebook/price list ONLY
        assertThat(service.assertPartnerCanAccessAccount(FixtureTenants.A, partner.id(), scopedCustomer.getId())
                .customerOrganizationId()).isEqualTo(scopedCustomer.getId());
        service.assertPartnerCanAccessPriceList(FixtureTenants.A, partner.id(), "pb-partner-gold");
        service.assertPartnerCanAccessPriceList(FixtureTenants.A, partner.id(), "pl-scoped-1");

        assertThatThrownBy(() -> service.assertPartnerCanAccessAccount(FixtureTenants.A, partner.id(), unscopedCustomer.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.assertPartnerCanAccessPriceList(FixtureTenants.A, partner.id(), "pb-direct-only"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // Cross-tenant isolation: Tenant B receives 404 on Tenant A's partner and sees empty list
        signIn(FixtureTenants.B, "oid-user-b");
        mockMvc.perform(get(PartnerOnboardingController.PATH + "/{id}", partner.id()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        mockMvc.perform(get(PartnerOnboardingController.PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        // Suspending partner revokes quoting access immediately
        signIn(FixtureTenants.A, "oid-admin-1");
        PartnerAccountResponse suspended = service.updateStatus(
                partner.id(), new UpdatePartnerStatusRequest(PartnerStatus.SUSPENDED));
        assertThat(suspended.status()).isEqualTo(PartnerStatus.SUSPENDED);
        assertThatThrownBy(() -> service.assertPartnerCanAccessAccount(FixtureTenants.A, partner.id(), scopedCustomer.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(PartnerOnboardingService.PARTNER_NOT_ACTIVE);
    }

    @Test
    @DisplayName("V31 migrates, rolls back cleanly with ZERO CASCADE, and re-migrates cleanly on PostgreSQL 16 (pinned target 31)")
    void flywayV31MigrateNonCascadeRollbackAndRemigrate() throws Exception {
        String migrationSql = readResource("db/migration/V31__partner_onboarding.sql");
        String rollbackSql = readResource("db/rollback/V31__drop_partner_onboarding.sql");
        assertThat(migrationSql).doesNotContainIgnoringCase("SET search_path");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).doesNotContainIgnoringCase("SET search_path");

        try (PostgreSQLContainer isolatedDb = new PostgreSQLContainer("postgres:16-alpine")) {
            isolatedDb.withDatabaseName("opencrm_v31")
                .withUsername("test")
                .withPassword("test");
            isolatedDb.start();
            String rawUrl = isolatedDb.getJdbcUrl();
            String jdbcUrlWithSchema = rawUrl + (rawUrl.contains("?") ? "&" : "?") + "currentSchema=crm";

            Flyway initialFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("31")
                    .load();
            initialFlyway.migrate();
            initialFlyway.validate();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "partner_accounts")).isTrue();
                assertThat(tableExists(conn, "partner_account_scopes")).isTrue();
                assertThat(flywayVersionRecorded(conn, "31")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                assertThat(tableExists(conn, "partner_account_scopes")).isFalse();
                assertThat(tableExists(conn, "partner_accounts")).isFalse();
                assertThat(flywayVersionRecorded(conn, "31")).isFalse();
                assertThat(tableExists(conn, "organizations")).isTrue();
            }

            Flyway remigrateFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("31")
                    .load();
            remigrateFlyway.migrate();
            remigrateFlyway.validate();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "partner_accounts")).isTrue();
                assertThat(tableExists(conn, "partner_account_scopes")).isTrue();
                assertThat(flywayVersionRecorded(conn, "31")).isTrue();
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
        try (InputStream in = PartnerOnboardingIntegrationTest.class.getClassLoader().getResourceAsStream(path)) {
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
