package com.opencrm.contract.workqueue;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 23 W23.3 PostgreSQL 16 integration proof for DRG-595 (contract ownership & read-only
 * Sales Ops / Finance visibility) and DRG-597 (shared /api/v1/lifecycle-changes work queues),
 * plus V1_40 append-only SQLSTATE 42501 trigger and isolated non-CASCADE rollback/re-migrate.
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
@DisplayName("Wave 23 W23.3 DRG-595 & DRG-597 PostgreSQL 16 IT + V1_40 append-only & rollback proof")
class VisibilityAndWorkQueueIntegrationTest {

    private static final String SHA_HEX = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(384L * 1024 * 1024));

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

    @Autowired
    private TransactionTemplate transactionTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    @Test
    @DisplayName("AC-595-1/2/3: owner edits draft, Sales Ops & Finance refused 403 READ_ONLY_FORBIDDEN, same-tenant audit 0 writes, cross-tenant 403 TENANT_MISMATCH")
    void visibilityOwnerReadOnlyAndCrossTenant() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID contractId = insertContract(tenantA, "CNT-595-" + tenantA.toString().substring(0, 8));
        UUID docId = insertAmendmentDocument(tenantA, contractId, "RENEW", "DRAFT", "PROV-595-" + contractId);
        String ownerOid = TestTokens.oidOf("rep-owner-595");

        // Assign initial owner via Admin break-glass
        mockMvc.perform(put("/api/v1/contracts/{id}/ownership", contractId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin-595", "Admin").tenant(tenantA.toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newOwnerId\":\"" + ownerOid + "\",\"reason\":\"Initial owner assignment\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerActorId").value(ownerOid))
                .andExpect(jsonPath("$.data.documentsRevised").value(false));

        // AC-595-1: owner may EDIT draft
        mockMvc.perform(post("/api/v1/contracts/{id}/visibility/evaluate", contractId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-owner-595", "CPQ.User").tenant(tenantA.toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"EDIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value(true))
                .andExpect(jsonPath("$.data.writes").value(0));

        // AC-595-2: Sales Ops and Finance refused 403 READ_ONLY_FORBIDDEN across EDIT, SUBMIT, APPROVE, EXECUTE
        for (String scope : List.of("sales-ops.read", "finance.read")) {
            for (String verb : List.of("EDIT", "SUBMIT", "APPROVE", "EXECUTE")) {
                mockMvc.perform(post("/api/v1/contracts/{id}/visibility/evaluate", contractId)
                                .with(readOnlyJwt(tenantA, "reader-" + scope, scope))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"action\":\"" + verb + "\"}"))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.errorCode").value("READ_ONLY_FORBIDDEN"));
            }
        }

        // AC-595-3: same-tenant READ_AUDIT succeeds with writes = 0 and returns audit_event_ids; cross-tenant 403 TENANT_MISMATCH
        long auditCountBefore = countTable("contract_ownership_audit");
        mockMvc.perform(get("/api/v1/contracts/{id}/visibility/audit", contractId)
                        .with(readOnlyJwt(tenantA, "ops-reader-a", "sales-ops.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value(true))
                .andExpect(jsonPath("$.data.writes").value(0))
                .andExpect(jsonPath("$.data.auditEventIds.length()").value(1));
        assertThat(countTable("contract_ownership_audit")).isEqualTo(auditCountBefore);

        mockMvc.perform(get("/api/v1/contracts/{id}/visibility/audit", contractId)
                        .with(readOnlyJwt(tenantB, "ops-reader-b", "sales-ops.read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_MISMATCH"));

        // Ownership transfer updates side table and audit without touching amendment_documents
        Integer docVersionBefore = jdbcTemplate.queryForObject(
                "SELECT version FROM amendment_documents WHERE id = ?", Integer.class, docId);
        mockMvc.perform(put("/api/v1/contracts/{id}/ownership", contractId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-owner-595", "CPQ.User").tenant(tenantA.toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newOwnerId\":\"rep-next-595\",\"reason\":\"Account handoff\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerActorId").value("rep-next-595"))
                .andExpect(jsonPath("$.data.documentsRevised").value(false));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT version FROM amendment_documents WHERE id = ?", Integer.class, docId))
                .isEqualTo(docVersionBefore);
        assertThat(countTable("contract_ownership_audit")).isEqualTo(auditCountBefore + 1);
    }

    @Test
    @DisplayName("AC-597-1/2/3: RENEWALS and AMENDMENTS queues partition shared rows, SUSPEND in neither, owner sets & clears dueOn, Sales Ops 403 ASSIGNMENT_FORBIDDEN")
    void workQueuesPartitionAndOwnerAssignment() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID contractId = insertContract(tenantId, "CNT-597-" + tenantId.toString().substring(0, 8));
        UUID renewDoc = insertAmendmentDocument(tenantId, contractId, "RENEW", "DRAFT", "PROV-RENEW-" + contractId);
        UUID amendDoc = insertAmendmentDocument(tenantId, contractId, "AMEND", "IN_REVIEW", "PROV-AMEND-" + contractId);
        UUID suspendDoc = insertAmendmentDocument(tenantId, contractId, "SUSPEND", "DRAFT", "PROV-SUSPEND-" + contractId);
        UUID appliedRenewDoc = insertAmendmentDocument(tenantId, contractId, "RENEW", "APPLIED", "PROV-APPLIED-" + contractId);

        String ownerOid = TestTokens.oidOf("rep-owner-597");
        mockMvc.perform(put("/api/v1/contracts/{id}/ownership", contractId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin-597", "Admin").tenant(tenantId.toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newOwnerId\":\"" + ownerOid + "\",\"reason\":\"Queue test owner\"}"))
                .andExpect(status().isOk());

        String ownerBearer = TestTokens.user("rep-owner-597", "CPQ.User").tenant(tenantId.toString()).bearer();

        // AC-597-1 & AC-597-2: RENEWALS has only working RENEW (no AMEND, no SUSPEND, no APPLIED; dueOn null)
        mockMvc.perform(get("/api/v1/lifecycle-changes")
                        .param("queue", "RENEWALS")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.copiedTable").value(false))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].documentId").value(renewDoc.toString()))
                .andExpect(jsonPath("$.data.items[0].intent").value("RENEW"))
                .andExpect(jsonPath("$.data.items[0].dueOn").doesNotExist());

        // includeTerminal=true includes APPLIED RENEW
        mockMvc.perform(get("/api/v1/lifecycle-changes")
                        .param("queue", "RENEWALS")
                        .param("includeTerminal", "true")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2));

        // AMENDMENTS has only AMEND (neither RENEW nor SUSPEND)
        mockMvc.perform(get("/api/v1/lifecycle-changes")
                        .param("queue", "AMENDMENTS")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.copiedTable").value(false))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].documentId").value(amendDoc.toString()))
                .andExpect(jsonPath("$.data.items[0].intent").value("AMEND"));

        // Verify SUSPEND row exists in shared table but appeared in neither queue
        assertThat(jdbcTemplate.queryForObject(
                "SELECT intent FROM amendment_documents WHERE id = ?", String.class, suspendDoc))
                .isEqualTo("SUSPEND");

        // AC-597-3: owner sets dueOn and assignee; Sales Ops refused 403 ASSIGNMENT_FORBIDDEN
        mockMvc.perform(put("/api/v1/lifecycle-changes/{id}/assignment", renewDoc)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":\"" + ownerOid + "\",\"dueOn\":\"2026-07-15\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dueOn").value("2026-07-15"))
                .andExpect(jsonPath("$.data.copiedTable").value(false));

        mockMvc.perform(get("/api/v1/lifecycle-changes")
                        .param("queue", "RENEWALS")
                        .with(readOnlyJwt(tenantId, "ops-reader-597", "sales-ops.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].dueOn").value("2026-07-15"));

        mockMvc.perform(put("/api/v1/lifecycle-changes/{id}/assignment", renewDoc)
                        .with(readOnlyJwt(tenantId, "ops-reader-597", "sales-ops.read"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":\"ops-reader-597\",\"dueOn\":\"2026-08-01\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ASSIGNMENT_FORBIDDEN"));

        // Owner clears dueOn back to NULL
        mockMvc.perform(put("/api/v1/lifecycle-changes/{id}/assignment", renewDoc)
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":null,\"dueOn\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dueOn").doesNotExist());
    }

    @Test
    @DisplayName("contract_ownership_audit append-only trigger rejects UPDATE, DELETE, and TRUNCATE with SQLSTATE 42501")
    void ownershipAuditIsAppendOnly() {
        UUID tenantId = UUID.randomUUID();
        UUID contractId = insertContract(tenantId, "CNT-AUD-" + tenantId.toString().substring(0, 8));
        UUID eventId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO contract_ownership_audit (
                    id, tenant_id, contract_id, event_type, previous_owner_id, new_owner_id, actor_id, reason
                ) VALUES (?, ?, ?, 'OWNER_ASSIGNED', NULL, 'rep-1', 'admin-1', 'Append-only check')
                """, eventId, tenantId, contractId);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE contract_ownership_audit SET reason = 'tampered' WHERE id = ?", eventId))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("42501"));

        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM contract_ownership_audit WHERE id = ?", eventId))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("42501"));

        assertThatThrownBy(() -> jdbcTemplate.execute("TRUNCATE TABLE contract_ownership_audit"))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("42501"));
    }

    @Test
    @DisplayName("V1_40 migrate -> manual non-CASCADE rollback -> clean re-migrate on isolated database")
    void v140RollbackAndRemigrate() throws Exception {
        String isolatedDb = "v140_rollback_test";
        try (Connection adminConn = POSTGRES.createConnection("");
             Statement st = adminConn.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + isolatedDb);
            st.execute("CREATE DATABASE " + isolatedDb);
        }

        String isolatedUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + isolatedDb);
        DriverManagerDataSource ds = new DriverManagerDataSource(
                isolatedUrl, POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration")
                .target("1.40")
                .load()
                .migrate();

        JdbcTemplate isolatedJdbc = new JdbcTemplate(ds);
        assertThat(isolatedJdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1.40' AND success = true",
                Integer.class)).isEqualTo(1);
        assertThat(countExistingV140Tables(isolatedJdbc)).isEqualTo(3);

        Path rollbackPath = resolveRollbackScript();
        String rollbackSql = Files.readString(rollbackPath);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
        assertThat(rollbackSql.toLowerCase()).doesNotContain("search_path");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(isolatedJdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1.40'", Integer.class)).isZero();
        assertThat(countExistingV140Tables(isolatedJdbc)).isZero();

        // Re-migrate cleanly to target 1.40
        Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration")
                .target("1.40")
                .load()
                .migrate();

        assertThat(isolatedJdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1.40' AND success = true",
                Integer.class)).isEqualTo(1);
        assertThat(countExistingV140Tables(isolatedJdbc)).isEqualTo(3);
    }

    private static JwtRequestPostProcessor readOnlyJwt(UUID tenantId, String actorOid, String scopeToken) {
        return jwt()
                .jwt(builder -> builder
                        .subject(actorOid)
                        .claim("oid", actorOid)
                        .claim("tid", tenantId.toString())
                        .claim("scp", "access_as_user " + scopeToken))
                .authorities(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor("CPQ.User")));
    }

    private UUID insertContract(UUID tenantId, String contractNumber) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO contracts (
                    tenant_id, contract_number, customer_account_id, term_model,
                    start_date, end_date, status, last_executed_seq, created_by
                ) VALUES (
                    ?, ?, ?, 'TERMED',
                    DATE '2026-01-01', DATE '2026-12-31', 'ACTIVE', 0, 'test-actor'
                ) RETURNING id
                """, UUID.class, tenantId, contractNumber, UUID.randomUUID());
    }

    private UUID insertAmendmentDocument(UUID tenantId, UUID contractId, String intent, String status, String provisionalNo) {
        return transactionTemplate.execute(tx -> {
            UUID docId = jdbcTemplate.queryForObject("""
                    INSERT INTO amendment_documents (
                        tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision,
                        intent, initiation_trigger, provisional_number, document_kind, status,
                        current_revision_no, signature_policy, action_date, contract_effective_date,
                        currency_code, tcv_delta, arr_delta, one_time_total, credit_total,
                        content_digest, evidence_class, created_by
                    ) VALUES (
                        ?, ?, ?, 1,
                        ?, 'MANUAL', ?, 'AMENDMENT', ?,
                        1, 'E_SIGN', DATE '2026-06-01', DATE '2026-06-01',
                        'USD', 0, 0, 0, 0,
                        ?, 'STANDARD', 'test-actor'
                    ) RETURNING id
                    """, UUID.class, tenantId, contractId, UUID.randomUUID(), intent, provisionalNo, status, SHA_HEX);
            jdbcTemplate.update("""
                    INSERT INTO amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision,
                        target_quote_id, content_digest, inputs_snapshot_ref, status_at_close, created_by
                    ) VALUES (
                        ?, 1, ?, 1,
                        ?, ?, 'snapshot://test', 'OPEN', 'test-actor'
                    )
                    """, docId, tenantId, UUID.randomUUID(), SHA_HEX);
            return docId;
        });
    }

    private long countTable(String table) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return count == null ? 0L : count;
    }

    private static int countExistingV140Tables(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_name IN ('contract_owners', 'contract_ownership_audit', 'amendment_queue_assignments')
                """, Integer.class);
        return count == null ? 0 : count;
    }

    private static String findSqlState(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx && sqlEx.getSQLState() != null) {
                return sqlEx.getSQLState();
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private static Path resolveRollbackScript() {
        Path fromModule = Path.of("src/main/resources/db/rollback/V1_40__revert_visibility_and_workqueue_side_tables.sql");
        if (Files.isRegularFile(fromModule)) {
            return fromModule;
        }
        return Path.of("services/contract-asset-management/src/main/resources/db/rollback/V1_40__revert_visibility_and_workqueue_side_tables.sql");
    }
}
