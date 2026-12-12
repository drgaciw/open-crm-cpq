package com.opencrm.crm.activity;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.BaseIntegrationTest;
import com.opencrm.crm.consent.ContactConsentService;
import com.opencrm.crm.consent.RecordConsentRequest;
import com.opencrm.crm.contact.ContactCreateRequest;
import com.opencrm.crm.contact.ContactDto;
import com.opencrm.crm.contact.ContactService;
import com.opencrm.crm.fields.FixtureTenants;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.retention.SuppressionListService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@Tag("docker")
@TestPropertySource(properties = {
        // Test-only 32-byte base64 AES-256 key (never shipped in production code or application*.yml).
        "opencrm.crm.mailbox.token-encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
@DisplayName("DRG-521 & DRG-522 Mailbox Sync & Contact Auto-Capture PostgreSQL 16 IT")
class MailboxSyncAutoCaptureIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private OrganizationRepository organizationRepository;
    @Autowired
    private ContactService contactService;
    @Autowired
    private ContactConsentService contactConsentService;
    @Autowired
    private SuppressionListService suppressionListService;
    @Autowired
    private ActivityService activityService;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanMailboxTables() {
        jdbc.update("DELETE FROM contact_capture_suggestions");
        jdbc.update("DELETE FROM activities");
        jdbc.update("DELETE FROM mailbox_connections");
        jdbc.update("DELETE FROM suppressed_contacts");
        jdbc.update("DELETE FROM suppressed_domains");
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("V30 migrate -> non-CASCADE rollback -> re-migrate on isolated PG16 (pinned target 30)")
    void v30MigrateRollbackRemigrateOnPostgres16() throws Exception {
        String migrationSql = readResource("db/migration/V30__mailbox_sync_and_autocapture.sql");
        String rollbackSql = readResource("db/rollback/V30__drop_mailbox_sync_and_autocapture.sql");

        assertThat(migrationSql).doesNotContainIgnoringCase("SET search_path");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).doesNotContainIgnoringCase("SET search_path");

        try (PostgreSQLContainer<?> isolatedDb = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("opencrm_v30_test")
                .withUsername("test")
                .withPassword("test")
                .withInitScript("db/init-test.sql")) {
            isolatedDb.start();

            Flyway initialFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("30")
                    .load();
            initialFlyway.migrate();
            initialFlyway.validate();

            String jdbcUrlWithSchema = isolatedDb.getJdbcUrl()
                    + (isolatedDb.getJdbcUrl().contains("?") ? "&" : "?")
                    + "currentSchema=crm";

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "mailbox_connections")).isTrue();
                assertThat(tableExists(conn, "contact_capture_suggestions")).isTrue();
                assertThat(columnExists(conn, "activities", "owner_user_id")).isTrue();
                assertThat(columnExists(conn, "activities", "body_shared")).isTrue();
                assertThat(columnExists(conn, "activities", "mailbox_connection_id")).isTrue();
                assertThat(flywayVersionRecorded(conn, "30")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                assertThat(tableExists(conn, "mailbox_connections")).isFalse();
                assertThat(tableExists(conn, "contact_capture_suggestions")).isFalse();
                assertThat(columnExists(conn, "activities", "owner_user_id")).isFalse();
                assertThat(columnExists(conn, "activities", "body_shared")).isFalse();
                assertThat(columnExists(conn, "activities", "mailbox_connection_id")).isFalse();
                assertThat(flywayVersionRecorded(conn, "30")).isFalse();
                assertThat(tableExists(conn, "activities")).isTrue();
            }

            Flyway remigrateFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("30")
                    .load();
            remigrateFlyway.migrate();
            remigrateFlyway.validate();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "mailbox_connections")).isTrue();
                assertThat(tableExists(conn, "contact_capture_suggestions")).isTrue();
                assertThat(columnExists(conn, "activities", "body_shared")).isTrue();
                assertThat(flywayVersionRecorded(conn, "30")).isTrue();
            }
        }
    }

    @Test
    @DisplayName("Encrypted connect -> throttle -> personal drop -> consent gate -> metadata redaction/share -> auto-capture -> disconnect clears tokens")
    void endToEndMailboxSyncAndAutoCaptureLifecycle() throws Exception {
        signIn(FixtureTenants.A, "oid-seller-1");

        Organization acme = organizationRepository.saveAndFlush(Organization.builder()
                .name("Acme Sync Corp")
                .websiteDomain("acme-sync.example")
                .build());

        ContactDto consentedContact = contactService.create(ContactCreateRequest.builder()
                .firstName("Clara")
                .lastName("Consented")
                .email("clara@acme-sync.example")
                .organizationId(acme.getId())
                .build());
        contactConsentService.record(consentedContact.getId(), FixtureTenants.A,
                new RecordConsentRequest(MailboxSyncService.CONSENT_PURPOSE_EMAIL_PROCESSING, "web_form"));

        ContactDto unconsentedContact = contactService.create(ContactCreateRequest.builder()
                .firstName("NoConsent")
                .lastName("Buyer")
                .email("noconsent@other-biz.example")
                .build());

        suppressionListService.suppressEmail(
                FixtureTenants.A, "erased@acme-sync.example", "DSAR erasure", "oid-admin-1");
        suppressionListService.suppressDomain(
                FixtureTenants.A, "blocked-sync.example", "Do not contact domain", "oid-admin-1");

        // 1. Over-broad OAuth scope rejected (400 INVALID_OAUTH_SCOPE)
        mockMvc.perform(post("/api/v1/mailbox/connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "provider": "GOOGLE",
                                  "mailboxEmail": "seller@ourcompany.example",
                                  "scopes": ["gmail.readonly", "mail.send"],
                                  "accessToken": "ya29.secret-access-token"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_OAUTH_SCOPE"));

        // 2. Manual ActivityService.create still rejects EMAIL/MEETING
        assertThatThrownBy(() -> activityService.create(ActivityCreateRequest.builder()
                .type(ActivityType.EMAIL)
                .contactId(consentedContact.getId())
                .subject("Direct email attempt")
                .body("Should fail")
                .build()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("ACTIVITY_INGEST_NOT_IMPLEMENTED");

        // 3. Connect with least-privilege scopes -> AES-256-GCM ciphertext stored in DB, zero tokens in API response
        String accessSecret = "ya29.secret-access-token-12345";
        String refreshSecret = "1//secret-refresh-token-67890";
        String connectResp = mockMvc.perform(post("/api/v1/mailbox/connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "provider": "GOOGLE",
                                  "mailboxEmail": "seller@ourcompany.example",
                                  "scopes": ["gmail.readonly", "calendar.readonly"],
                                  "accessToken": "%s",
                                  "refreshToken": "%s"
                                }
                                """.formatted(accessSecret, refreshSecret)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CONNECTED"))
                .andExpect(jsonPath("$.data.autoCreate").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(connectResp).doesNotContain(accessSecret).doesNotContain(refreshSecret);

        Long connId = jdbc.queryForObject(
                "SELECT id FROM mailbox_connections WHERE tenant_id = ? AND user_id = ?",
                Long.class, FixtureTenants.A, "oid-seller-1");
        Map<String, Object> storedRow = jdbc.queryForMap(
                "SELECT encrypted_access_token, encrypted_refresh_token FROM mailbox_connections WHERE id = ?", connId);
        assertThat(storedRow.get("encrypted_access_token").toString()).isNotBlank().doesNotContain(accessSecret);
        assertThat(storedRow.get("encrypted_refresh_token").toString()).isNotBlank().doesNotContain(refreshSecret);

        // 4. Provider 429 throttling persists retry_after + last_error + THROTTLED and blocks premature retry
        Instant retryFuture = Instant.now().plus(5, ChronoUnit.MINUTES);
        mockMvc.perform(post("/api/v1/mailbox/connections/{id}/sync", connId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "providerRetryAfter": "%s",
                                  "providerError": "Gmail API 429 userRateLimitExceeded"
                                }
                                """.formatted(retryFuture.toString())))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("MAILBOX_THROTTLED"))
                .andExpect(jsonPath("$.data.status").value("THROTTLED"))
                .andExpect(jsonPath("$.data.lastError").value("Gmail API 429 userRateLimitExceeded"));

        mockMvc.perform(post("/api/v1/mailbox/connections/{id}/sync", connId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("MAILBOX_THROTTLED"));

        // Expire throttle window and run incremental sync batch
        jdbc.update("UPDATE mailbox_connections SET retry_after = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(10)), connId);

        String syncBatch = """
                {
                  "nextCursor": "gmail-history-1002",
                  "items": [
                    {
                      "type": "EMAIL",
                      "externalRef": "thr-personal-1",
                      "subject": "Weekend dinner",
                      "body": "Personal family note",
                      "participants": [
                        {"email": "seller@ourcompany.example", "displayName": "Seller"},
                        {"email": "mom@gmail.com", "displayName": "Mom"}
                      ]
                    },
                    {
                      "type": "EMAIL",
                      "externalRef": "thr-noconsent-1",
                      "subject": "Unconsented thread",
                      "body": "Must not be stored",
                      "participants": [
                        {"email": "seller@ourcompany.example", "displayName": "Seller"},
                        {"email": "noconsent@other-biz.example", "displayName": "NoConsent Buyer"}
                      ]
                    },
                    {
                      "type": "EMAIL",
                      "externalRef": "thr-acme-1",
                      "subject": "Q4 Renewal Discussion",
                      "body": "Private negotiation details on renewal terms.",
                      "participants": [
                        {"email": "seller@ourcompany.example", "displayName": "Seller"},
                        {"email": "clara@acme-sync.example", "displayName": "Clara Consented"},
                        {"email": "new.colleague@acme-sync.example", "displayName": "Alex Rivera"},
                        {"email": "erased@acme-sync.example", "displayName": "Erased Person"},
                        {"email": "friend@gmail.com", "displayName": "Gmail Guest"}
                      ]
                    }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/mailbox/connections/{id}/sync", connId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(syncBatch))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONNECTED"))
                .andExpect(jsonPath("$.data.syncCursor").value("gmail-history-1002"))
                .andExpect(jsonPath("$.data.ingestedCount").value(1))
                .andExpect(jsonPath("$.data.droppedPersonalCount").value(1))
                .andExpect(jsonPath("$.data.skippedNoConsentCount").value(1))
                .andExpect(jsonPath("$.data.suppressedSkippedCount").value(1))
                .andExpect(jsonPath("$.data.suggestionsCreatedCount").value(2))
                .andExpect(jsonPath("$.data.contactsAutoCreatedCount").value(0));

        // Verify ZERO personal or unconsented activities persisted; only thr-acme-1 exists
        assertThat(jdbc.queryForObject("SELECT count(*) FROM activities", Integer.class)).isEqualTo(1);
        Long activityId = jdbc.queryForObject(
                "SELECT id FROM activities WHERE email_thread_ref = 'thr-acme-1'", Long.class);

        // Idempotent replay does not duplicate activity
        mockMvc.perform(post("/api/v1/mailbox/connections/{id}/sync", connId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(syncBatch))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ingestedCount").value(0))
                .andExpect(jsonPath("$.data.duplicateSkippedCount").value(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM activities", Integer.class)).isEqualTo(1);

        // 5. Metadata-only default visibility (ADR-030 D-05): other user sees redacted body until owner shares
        assertThat(activityService.getById(activityId).getBody())
                .isEqualTo("Private negotiation details on renewal terms.");

        signIn(FixtureTenants.A, "oid-colleague-2");
        ActivityDto colleagueView = activityService.getById(activityId);
        assertThat(colleagueView.getSubject()).isEqualTo("Q4 Renewal Discussion");
        assertThat(colleagueView.getEmailThreadRef()).isEqualTo("thr-acme-1");
        assertThat(colleagueView.isBodyShared()).isFalse();
        assertThat(colleagueView.getBody()).isNull();

        Page<ActivityDto> colleagueTimeline = activityService.timeline(
                null, consentedContact.getId(), null, null, PageRequest.of(0, 10));
        assertThat(colleagueTimeline.getContent()).hasSize(1);
        assertThat(colleagueTimeline.getContent().getFirst().getBody()).isNull();

        // Non-owner cannot share body (403)
        mockMvc.perform(post("/api/v1/mailbox/activities/{id}/share", activityId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACTIVITY_SHARE_FORBIDDEN"));

        // Owner explicitly shares body -> colleague can now read body
        signIn(FixtureTenants.A, "oid-seller-1");
        mockMvc.perform(post("/api/v1/mailbox/activities/{id}/share", activityId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bodyShared").value(true));

        signIn(FixtureTenants.A, "oid-colleague-2");
        assertThat(activityService.getById(activityId).getBody())
                .isEqualTo("Private negotiation details on renewal terms.");

        // 6. DRG-522 Suggestions review (auto_create=false default): suppressed skipped, free-mail has null org
        signIn(FixtureTenants.A, "oid-seller-1");
        List<Map<String, Object>> suggestions = jdbc.queryForList(
                "SELECT id, email, inferred_domain, inferred_organization_id, status FROM contact_capture_suggestions ORDER BY email");
        assertThat(suggestions).hasSize(2);
        assertThat(suggestions).noneMatch(row -> "erased@acme-sync.example".equals(row.get("email")));

        Map<String, Object> freeMailSuggestion = suggestions.stream()
                .filter(row -> "friend@gmail.com".equals(row.get("email"))).findFirst().orElseThrow();
        assertThat(freeMailSuggestion.get("inferred_domain")).isNull();
        assertThat(freeMailSuggestion.get("inferred_organization_id")).isNull();

        Map<String, Object> bizSuggestion = suggestions.stream()
                .filter(row -> "new.colleague@acme-sync.example".equals(row.get("email"))).findFirst().orElseThrow();
        assertThat(bizSuggestion.get("inferred_domain")).isEqualTo("acme-sync.example");
        assertThat(((Number) bizSuggestion.get("inferred_organization_id")).longValue()).isEqualTo(acme.getId());

        // Approve business suggestion -> creates active Contact linked to Acme Sync Corp
        long orgCountBefore = organizationRepository.count();
        mockMvc.perform(post("/api/v1/mailbox/suggestions/{id}/approve", bizSuggestion.get("id")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.createdContactId").isNumber());

        // Dismiss free-mail suggestion -> never creates contact or org
        mockMvc.perform(post("/api/v1/mailbox/suggestions/{id}/dismiss", freeMailSuggestion.get("id")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISMISSED"));
        assertThat(organizationRepository.count()).isEqualTo(orgCountBefore);

        // 7. Opt-in auto_create=true -> auto-creates business contact linked to matched org, still skips suppressed domain
        mockMvc.perform(put("/api/v1/mailbox/connections/{id}/auto-capture", connId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoCreate\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.autoCreate").value(true));

        mockMvc.perform(post("/api/v1/mailbox/connections/{id}/sync", connId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nextCursor": "gmail-history-1003",
                                  "items": [
                                    {
                                      "type": "MEETING",
                                      "externalRef": "cal-evt-2026-q4",
                                      "subject": "Executive QBR",
                                      "body": "Agenda notes",
                                      "participants": [
                                        {"email": "seller@ourcompany.example", "displayName": "Seller"},
                                        {"email": "vp.ops@acme-sync.example", "displayName": "Jordan Lee"},
                                        {"email": "nope@blocked-sync.example", "displayName": "Blocked Domain"}
                                      ]
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ingestedCount").value(1))
                .andExpect(jsonPath("$.data.suppressedSkippedCount").value(1))
                .andExpect(jsonPath("$.data.contactsAutoCreatedCount").value(1));

        Long autoCreatedOrgId = jdbc.queryForObject(
                "SELECT organization_id FROM contacts WHERE LOWER(email) = 'vp.ops@acme-sync.example' AND is_deleted = FALSE",
                Long.class);
        assertThat(autoCreatedOrgId).isEqualTo(acme.getId());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM contacts WHERE LOWER(email) = 'nope@blocked-sync.example'", Integer.class))
                .isEqualTo(0);

        // 8. Disconnect clears encrypted tokens and blocks further syncs
        mockMvc.perform(delete("/api/v1/mailbox/connections/{id}", connId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISCONNECTED"));

        Map<String, Object> afterDisconnect = jdbc.queryForMap(
                "SELECT encrypted_access_token, encrypted_refresh_token, token_expires_at, status FROM mailbox_connections WHERE id = ?",
                connId);
        assertThat(afterDisconnect.get("encrypted_access_token")).isNull();
        assertThat(afterDisconnect.get("encrypted_refresh_token")).isNull();
        assertThat(afterDisconnect.get("token_expires_at")).isNull();
        assertThat(afterDisconnect.get("status")).isEqualTo("DISCONNECTED");

        mockMvc.perform(post("/api/v1/mailbox/connections/{id}/sync", connId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MAILBOX_DISCONNECTED"));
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

    private static boolean columnExists(Connection conn, String tableName, String columnName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'crm' AND table_name = ? AND column_name = ?
                """)) {
            ps.setString(1, tableName);
            ps.setString(2, columnName);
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
        try (InputStream in = MailboxSyncAutoCaptureIntegrationTest.class.getClassLoader().getResourceAsStream(path)) {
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
