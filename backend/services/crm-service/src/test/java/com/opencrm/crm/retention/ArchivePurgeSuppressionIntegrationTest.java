package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.BaseIntegrationTest;
import com.opencrm.crm.contact.ContactCreateRequest;
import com.opencrm.crm.contact.ContactDto;
import com.opencrm.crm.contact.ContactService;
import com.opencrm.crm.fact.EvidenceKind;
import com.opencrm.crm.fact.EvidenceRequest;
import com.opencrm.crm.fact.FactLedgerService;
import com.opencrm.crm.fact.FactSubjectType;
import com.opencrm.crm.fact.ProposeFactRequest;
import com.opencrm.crm.fields.FixtureTenants;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@Tag("docker")
@DisplayName("DRG-516 Archive, Purge, Legal-Hold Gate & Suppression PostgreSQL 16 IT")
class ArchivePurgeSuppressionIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ContactService contactService;
    @Autowired
    private OrganizationRepository organizationRepository;
    @Autowired
    private LegalHoldService legalHoldService;
    @Autowired
    private RetentionPolicyService retentionPolicyService;
    @Autowired
    private SuppressionListService suppressionListService;
    @Autowired
    private FactLedgerService factLedgerService;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanSuppressionAndPurgeTables() {
        jdbc.update("DELETE FROM crm_purge_audit");
        jdbc.update("DELETE FROM suppressed_contacts");
        jdbc.update("DELETE FROM suppressed_domains");
        jdbc.update("DELETE FROM crm_fact_evidence");
        jdbc.update("DELETE FROM crm_fact");
        jdbc.update("DELETE FROM activities");
        jdbc.update("DELETE FROM field_value");
        jdbc.update("DELETE FROM field_definition");
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("V29 migrate -> non-CASCADE rollback -> re-migrate on isolated PG16 (pinned target 29)")
    void v29MigrateRollbackRemigrateOnPostgres16() throws Exception {
        String migrationSql = readResource("db/migration/V29__crm_archive_purge_suppression.sql");
        String rollbackSql = readResource("db/rollback/V29__drop_crm_archive_purge_suppression.sql");

        assertThat(migrationSql).doesNotContainIgnoringCase("SET search_path");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).doesNotContainIgnoringCase("SET search_path");

        try (PostgreSQLContainer isolatedDb = new PostgreSQLContainer("postgres:16-alpine")) {
            isolatedDb.withDatabaseName("opencrm_v29_test")
                .withUsername("test")
                .withPassword("test")
                .withInitScript("db/init-test.sql");
            isolatedDb.start();

            Flyway initialFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("29")
                    .load();
            initialFlyway.migrate();
            initialFlyway.validate();

            String jdbcUrlWithSchema = isolatedDb.getJdbcUrl()
                    + (isolatedDb.getJdbcUrl().contains("?") ? "&" : "?")
                    + "currentSchema=crm";

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "suppressed_contacts")).isTrue();
                assertThat(tableExists(conn, "suppressed_domains")).isTrue();
                assertThat(tableExists(conn, "crm_purge_audit")).isTrue();
                assertThat(columnExists(conn, "contacts", "archived_at")).isTrue();
                assertThat(columnExists(conn, "organizations", "archived_by")).isTrue();
                assertThat(columnExists(conn, "leads", "archived_at")).isTrue();
                assertThat(columnExists(conn, "deals", "archived_by")).isTrue();
                assertThat(flywayVersionRecorded(conn, "29")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                assertThat(tableExists(conn, "suppressed_contacts")).isFalse();
                assertThat(tableExists(conn, "suppressed_domains")).isFalse();
                assertThat(tableExists(conn, "crm_purge_audit")).isFalse();
                assertThat(columnExists(conn, "contacts", "archived_at")).isFalse();
                assertThat(columnExists(conn, "organizations", "archived_by")).isFalse();
                assertThat(columnExists(conn, "leads", "archived_at")).isFalse();
                assertThat(columnExists(conn, "deals", "archived_by")).isFalse();
                assertThat(flywayVersionRecorded(conn, "29")).isFalse();
                assertThat(tableExists(conn, "contacts")).isTrue();
                assertThat(tableExists(conn, "organizations")).isTrue();
            }

            Flyway remigrateFlyway = Flyway.configure()
                    .dataSource(isolatedDb.getJdbcUrl(), isolatedDb.getUsername(), isolatedDb.getPassword())
                    .schemas("crm")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("crm_base_currency", "USD"))
                    .target("29")
                    .load();
            remigrateFlyway.migrate();
            remigrateFlyway.validate();

            try (Connection conn = DriverManager.getConnection(
                    jdbcUrlWithSchema, isolatedDb.getUsername(), isolatedDb.getPassword())) {
                assertThat(tableExists(conn, "suppressed_contacts")).isTrue();
                assertThat(tableExists(conn, "suppressed_domains")).isTrue();
                assertThat(tableExists(conn, "crm_purge_audit")).isTrue();
                assertThat(columnExists(conn, "contacts", "archived_at")).isTrue();
                assertThat(flywayVersionRecorded(conn, "29")).isTrue();
            }
        }
    }

    @Test
    @DisplayName("Archive -> restore -> legal hold blocks purge -> release -> purge removes dependents, writes SHA-256 suppression & PII-free audit -> blocks re-import")
    void archiveRestoreLegalHoldGatePurgeSuppressionAndPiiFreeAuditEndToEnd() throws Exception {
        signIn(FixtureTenants.A, "oid-admin-1");
        String erasedEmail = "alice.erasure@acme-erasure.example";

        Organization org = organizationRepository.saveAndFlush(Organization.builder()
                .name("Acme Erasure Corp")
                .websiteDomain("acme-erasure.example")
                .build());
        ContactDto contact = contactService.create(ContactCreateRequest.builder()
                .firstName("Alice")
                .lastName("Erasure")
                .email(erasedEmail)
                .organizationId(org.getId())
                .build());

        // Seed dependent rows across crm_fact + crm_fact_evidence, activities, and field_value
        Long factId = jdbc.queryForObject(
                """
                INSERT INTO crm_fact (uuid, tenant_id, subject_type, subject_id, field_key, fact_value,
                                      status, method, score, band, weight_catalog_version, sensitive,
                                      contradicting, writer_kind, observed_at)
                VALUES (?, ?, 'CONTACT', ?, 'job_title', 'VP Privacy', 'APPLIED', 'manual', 0.9000,
                        'VERIFIED', 'adr-028-v1', false, false, 'HUMAN', NOW())
                RETURNING id
                """,
                Long.class,
                UUID.randomUUID().toString(),
                FixtureTenants.A,
                Long.toString(contact.getId())
        );
        jdbc.update(
                """
                INSERT INTO crm_fact_evidence (fact_id, kind, weight, observed_at, asserted_value, sort_order)
                VALUES (?, 'SIGNATURE_BLOCK', 0.9000, NOW(), 'VP Privacy', 0)
                """,
                factId
        );
        jdbc.update(
                """
                INSERT INTO activities (uuid, type, subject, body, contact_id, organization_id,
                                        author_id, author_kind, occurred_at)
                VALUES (?, 'NOTE', 'Privacy intake note', 'Contact requested erasure', ?, ?,
                        'oid-admin-1', 'USER', NOW())
                """,
                UUID.randomUUID().toString(),
                contact.getId(),
                org.getId()
        );
        Long fieldDefId = jdbc.queryForObject(
                """
                INSERT INTO field_definition (tenant, entity, "key", label, type, required,
                                              show_on_record, show_on_list, position, agent_filled,
                                              created_by, updated_by)
                VALUES (?, 'contact', 'privacy_tier', 'Privacy Tier', 'text', false,
                        true, false, 1, false, 'oid-admin-1', 'oid-admin-1')
                RETURNING id
                """,
                Long.class,
                FixtureTenants.A
        );
        jdbc.update(
                """
                INSERT INTO field_value (definition_id, contact_id, "text", created_by, updated_by)
                VALUES (?, ?, 'GDPR-Strict', 'oid-admin-1', 'oid-admin-1')
                """,
                fieldDefId,
                contact.getId()
        );

        // 1. Archive -> hidden from active reads
        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/archive", contact.getUuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("ARCHIVED"))
                .andExpect(jsonPath("$.data.archivedBy").value("oid-admin-1"));

        assertThatThrownBy(() -> contactService.getById(contact.getId()))
                .isInstanceOf(ResourceNotFoundException.class);

        // 2. Restore -> visible again
        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/restore", contact.getUuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("ACTIVE"))
                .andExpect(jsonPath("$.data.archivedAt").doesNotExist());

        assertThat(contactService.getById(contact.getId()).getEmail()).isEqualTo(erasedEmail);

        // 3. Place BC-20-05 legal hold -> BOTH retention-due and on-demand purge MUST fail 409 LEGAL_HOLD_ACTIVE
        LegalHoldService.PlaceResult hold = legalHoldService.place(
                FixtureTenants.A, new LegalHoldRequest("CONTACT", contact.getUuid(), "Litigation preservation"));

        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/purge", contact.getUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"onDemand\":true,\"reason\":\"DSAR erasure request #42\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("LEGAL_HOLD_ACTIVE"));

        // Verify zero rows deleted while under legal hold
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contacts WHERE id = ?", Integer.class, contact.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM crm_fact WHERE id = ?", Integer.class, factId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM crm_purge_audit", Integer.class)).isEqualTo(0);

        // 4. Release legal hold -> retention-due purge still blocked with 409 RETENTION_NOT_DUE because contact is active
        legalHoldService.release(FixtureTenants.A, hold.hold().holdId(), new LegalHoldReleaseRequest("Matter closed"));

        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/purge", contact.getUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"onDemand\":false,\"reason\":\"Scheduled retention sweep\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("RETENTION_NOT_DUE"));

        // 5. On-demand erasure succeeds -> removes contact + all dependents, writes SHA-256 suppression & PII-free audit
        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/purge", contact.getUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"onDemand\":true,\"reason\":\"DSAR erasure request #42\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recordType").value("CONTACT"))
                .andExpect(jsonPath("$.data.recordId").value(contact.getUuid()))
                .andExpect(jsonPath("$.data.purgeMode").value("ON_DEMAND_ERASURE"))
                .andExpect(jsonPath("$.data.suppressionRecorded").value(true));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contacts WHERE id = ?", Integer.class, contact.getId())).isEqualTo(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM crm_fact WHERE id = ?", Integer.class, factId)).isEqualTo(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM crm_fact_evidence WHERE fact_id = ?", Integer.class, factId)).isEqualTo(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM activities WHERE contact_id = ?", Integer.class, contact.getId())).isEqualTo(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM field_value WHERE contact_id = ?", Integer.class, contact.getId())).isEqualTo(0);

        // Verify SHA-256 suppression row (zero plaintext email)
        String expectedHash = suppressionListService.hashEmail(erasedEmail);
        List<Map<String, Object>> suppressedRows = jdbc.queryForList(
                "SELECT tenant_id, email_sha256, reason, suppressed_by FROM suppressed_contacts WHERE tenant_id = ?",
                FixtureTenants.A);
        assertThat(suppressedRows).hasSize(1);
        assertThat(suppressedRows.getFirst().get("email_sha256")).isEqualTo(expectedHash);
        assertThat(suppressedRows.getFirst().toString()).doesNotContainIgnoringCase("alice.erasure");

        // Verify strictly PII-free crm_purge_audit row
        List<Map<String, Object>> auditRows = jdbc.queryForList("SELECT * FROM crm_purge_audit");
        assertThat(auditRows).hasSize(1);
        Map<String, Object> audit = auditRows.getFirst();
        assertThat(audit.keySet()).containsExactlyInAnyOrder(
                "id", "tenant_id", "record_type", "record_id", "purge_mode", "purged_at", "purged_by", "reason");
        assertThat(audit.get("record_id")).isEqualTo(contact.getUuid());
        assertThat(audit.toString()).doesNotContainIgnoringCase("alice").doesNotContainIgnoringCase("acme-erasure");

        // 6. Re-creating contact with same email (case/whitespace variation) fails 409 IDENTITY_SUPPRESSED
        assertThatThrownBy(() -> contactService.create(ContactCreateRequest.builder()
                .firstName("Alice")
                .lastName("Reimport")
                .email("  ALICE.ERASURE@ACME-ERASURE.EXAMPLE ")
                .build()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("IDENTITY_SUPPRESSED");
                });

        // 7. Enrichment fact proposal for suppressed email also fails 409 IDENTITY_SUPPRESSED
        ContactDto otherContact = contactService.create(ContactCreateRequest.builder()
                .firstName("Other")
                .lastName("Person")
                .email("other@clean.example")
                .build());
        ProposeFactRequest suppressedProposal = new ProposeFactRequest();
        suppressedProposal.setFieldKey("email");
        suppressedProposal.setValue(erasedEmail);
        suppressedProposal.setMethod("enrichment");
        EvidenceRequest ev = new EvidenceRequest();
        ev.setKind(EvidenceKind.SIGNATURE_BLOCK);
        ev.setAssertedValue(erasedEmail);
        ev.setObservedAt(Instant.now());
        suppressedProposal.setEvidence(List.of(ev));

        assertThatThrownBy(() -> factLedgerService.propose(
                FactSubjectType.CONTACT, otherContact.getId(), FixtureTenants.A, suppressedProposal))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("IDENTITY_SUPPRESSED");
                });

        // 8. Domain suppression blocks new contacts on that domain in Tenant A, but NOT Tenant B
        mockMvc.perform(post("/api/v1/retention/suppressions/domains")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"domain\":\"https://www.Blocked-Corp.Example/\",\"reason\":\"Do not contact domain\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.domainNormalized").value("blocked-corp.example"));

        mockMvc.perform(get("/api/v1/retention/suppressions/contacts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].emailSha256").value(expectedHash));

        mockMvc.perform(get("/api/v1/retention/suppressions/domains"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].domainNormalized").value("blocked-corp.example"));

        assertThatThrownBy(() -> contactService.create(ContactCreateRequest.builder()
                .firstName("Bob")
                .lastName("Blocked")
                .email("bob@blocked-corp.example")
                .build()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("IDENTITY_SUPPRESSED");

        signIn(FixtureTenants.B, "oid-admin-2");
        ContactDto tenantBContact = contactService.create(ContactCreateRequest.builder()
                .firstName("Bob")
                .lastName("OtherTenant")
                .email("bob@blocked-corp.example")
                .build());
        assertThat(tenantBContact.getId()).isNotNull();
    }

    @Test
    @DisplayName("Parent org legal hold blocks child contact purge; retention-due purge succeeds once retention window elapsed")
    void parentOrgLegalHoldBlocksChildPurgeAndRetentionDuePurgeSucceeds() throws Exception {
        signIn(FixtureTenants.A, "oid-admin-1");
        retentionPolicyService.set(FixtureTenants.A, "CONTACT", new RetentionPolicyRequest(30));

        Organization org = organizationRepository.saveAndFlush(Organization.builder()
                .name("Held Parent Org")
                .websiteDomain("held-parent.example")
                .build());
        ContactDto child = contactService.create(ContactCreateRequest.builder()
                .firstName("Child")
                .lastName("Contact")
                .email("child@held-parent.example")
                .organizationId(org.getId())
                .build());

        // Archive and backdate archived_at beyond the 30-day retention window
        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/archive", child.getUuid()))
                .andExpect(status().isOk());
        jdbc.update(
                "UPDATE contacts SET archived_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(45, ChronoUnit.DAYS)),
                child.getId()
        );

        // Place legal hold on parent organization -> blocks child contact purge
        LegalHoldService.PlaceResult orgHold = legalHoldService.place(
                FixtureTenants.A, new LegalHoldRequest("ORGANIZATION", org.getUuid(), "Parent org hold"));

        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/purge", child.getUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"onDemand\":false,\"reason\":\"Retention window elapsed\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("LEGAL_HOLD_ACTIVE"));

        // Release parent org hold -> retention-due purge now succeeds
        legalHoldService.release(FixtureTenants.A, orgHold.hold().holdId(), new LegalHoldReleaseRequest("Hold lifted"));

        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/purge", child.getUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"onDemand\":false,\"reason\":\"Retention window elapsed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.purgeMode").value("RETENTION_DUE"))
                .andExpect(jsonPath("$.data.suppressionRecorded").value(true));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contacts WHERE id = ?", Integer.class, child.getId())).isEqualTo(0);
    }

    @Test
    @DisplayName("PR #1385 Codex #2: purging CONTACT and ORGANIZATION cleans up V30 contact_capture_suggestions without FK violation")
    void purgeCleansUpContactCaptureSuggestionsWithoutForeignKeyViolation() throws Exception {
        signIn(FixtureTenants.A, "oid-admin-1");

        Organization org = organizationRepository.saveAndFlush(Organization.builder()
                .name("Capture Cleanup Corp")
                .websiteDomain("capture-cleanup.example")
                .build());
        ContactDto contact = contactService.create(ContactCreateRequest.builder()
                .firstName("Dana")
                .lastName("Capture")
                .email("dana@capture-cleanup.example")
                .organizationId(org.getId())
                .build());

        Long connId = jdbc.queryForObject(
                """
                INSERT INTO mailbox_connections
                    (tenant_id, user_id, provider, mailbox_email, oauth_scopes, status)
                VALUES (?, 'oid-admin-1', 'GOOGLE', 'rep@capture-cleanup.example', 'gmail.readonly', 'CONNECTED')
                RETURNING id
                """,
                Long.class,
                FixtureTenants.A);

        jdbc.update(
                """
                INSERT INTO contact_capture_suggestions
                    (tenant_id, mailbox_connection_id, email, display_name, inferred_domain,
                     inferred_organization_id, source_type, source_ref, status, created_contact_id)
                VALUES (?, ?, 'dana@capture-cleanup.example', 'Dana Capture', 'capture-cleanup.example',
                        ?, 'EMAIL', 'msg-1', 'APPROVED', ?)
                """,
                FixtureTenants.A, connId, org.getId(), contact.getId());
        jdbc.update(
                """
                INSERT INTO contact_capture_suggestions
                    (tenant_id, mailbox_connection_id, email, display_name, inferred_domain,
                     inferred_organization_id, source_type, source_ref, status)
                VALUES (?, ?, 'other@capture-cleanup.example', 'Other Person', 'capture-cleanup.example',
                        ?, 'EMAIL', 'msg-2', 'PENDING')
                """,
                FixtureTenants.A, connId, org.getId());

        // Purge contact -> deletes matching contact_capture_suggestions row (clears created_contact_id FK and PII)
        mockMvc.perform(post("/api/v1/retention/records/CONTACT/{id}/purge", contact.getUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"onDemand\":true,\"reason\":\"DSAR erasure with capture suggestion\"}"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contacts WHERE id = ?", Integer.class, contact.getId())).isEqualTo(0);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM contact_capture_suggestions WHERE created_contact_id = ? OR LOWER(email) = LOWER(?)",
                Integer.class, contact.getId(), "dana@capture-cleanup.example")).isEqualTo(0);

        // Purge organization -> nulls inferred_organization_id on remaining suggestion row without FK violation
        mockMvc.perform(post("/api/v1/retention/records/ORGANIZATION/{id}/purge", org.getUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"onDemand\":true,\"reason\":\"Org erasure with capture suggestion\"}"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM organizations WHERE id = ?", Integer.class, org.getId())).isEqualTo(0);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM contact_capture_suggestions WHERE inferred_organization_id = ?",
                Integer.class, org.getId())).isEqualTo(0);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM contact_capture_suggestions WHERE email = 'other@capture-cleanup.example' AND inferred_organization_id IS NULL",
                Integer.class)).isEqualTo(1);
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
        try (InputStream in = ArchivePurgeSuppressionIntegrationTest.class.getClassLoader().getResourceAsStream(path)) {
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
