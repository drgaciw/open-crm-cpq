package com.opencrm.contract.documents.apply;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.ChainIntegrityResult;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.controller.AmendmentAdminApplyController;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end PostgreSQL 16 + Spring Security 7 + BC-20 {@link AuditTrailService} integration proof
 * for DRG-582 / DRG-625 / DRG-628 ({@code AC-S4-10}): hold-on 503, opted-in multi-subscription apply,
 * chain-level 403 refusal auditing, anonymous 401 zero-audit, missing/blank/non-UUID {@code tid} 403
 * refusal auditing, creator-cannot-apply SoD 403 dual auditing, cross-tenant 404, and full BC-20
 * hash-chain integrity.
 *
 * <p>Never deletes from {@code audit_entries} (protected by V1_31 append-only triggers); asserts
 * delta counts and per-document queries instead.
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.amendment.s4.enabled=true",
        "opencrm.amendment.routing.document-path-tenants=aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
})
class AmendmentAdminApplySecurityIntegrationTest {

    private static final UUID OPTED_IN_TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID NON_OPTED_IN_TENANT = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final String HASH = "ab".repeat(32);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = POSTGRES.getJdbcUrl();
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=contract";
        });
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private WebApplicationContext webContext;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AuditTrailService auditTrailService;

    private MockMvc mvc;

    @BeforeEach
    void setupMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    void holdOnNonOptedInTenantReturns503AndWritesDualRefusalAudit() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(NON_OPTED_IN_TENANT, documentId, "doc-creator");
        long beforeAudits = countAuditEntries();

        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(NON_OPTED_IN_TENANT.toString()).bearer())
                        .header(CorrelationIdFilter.HEADER, "corr-hold-503"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("ASSET_LIFECYCLE_HOLD"));

        assertThat(documentStatus(documentId)).isEqualTo("EXECUTED");
        assertThat(ledgerCount(documentId)).isZero();
        assertThat(eventCount(documentId, "APPLY_REFUSED", "ASSET_LIFECYCLE_HOLD")).isEqualTo(1L);
        assertThat(countAuditEntries()).isEqualTo(beforeAudits + 1L);

        List<Map<String, Object>> audits = auditEntriesFor(documentId);
        assertThat(audits).hasSize(1);
        assertThat(audits.getFirst().get("tenant_id")).isEqualTo(NON_OPTED_IN_TENANT.toString());
        assertThat(audits.getFirst().get("aggregate_type")).isEqualTo("AmendmentDocument");
        assertThat(audits.getFirst().get("principal")).isEqualTo("ops-admin");
        assertThat(audits.getFirst().get("action")).isEqualTo("APPLY_REFUSED");
        assertThat(String.valueOf(audits.getFirst().get("details")))
                .contains("reason=ASSET_LIFECYCLE_HOLD")
                .contains("correlationId=corr-hold-503");

        assertChainIntact();
    }

    @Test
    void optedInTenantNonCreatorAdminAppliesTwoSubscriptionsCleanly() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, "doc-creator");
        long beforeAudits = countAuditEntries();

        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer())
                        .header(CorrelationIdFilter.HEADER, "corr-happy-200"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(documentId.toString()))
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.replayed").value(false));

        assertThat(documentStatus(documentId)).isEqualTo("APPLIED");
        assertThat(ledgerCount(documentId)).isEqualTo(2L);
        assertThat(boundRatePeriodCount(documentId)).isEqualTo(2L);
        assertThat(countAuditEntries()).isEqualTo(beforeAudits);
        assertThat(auditEntriesFor(documentId)).isEmpty();
    }

    @Test
    void nonAdminRolesReceiveChainLevel403AndPersistDurableBc20RefusalAudits() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, "doc-creator");
        String[] roles = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Internal.Invoke"};

        for (String role : roles) {
            long beforeAudits = countAuditEntries();
            String corrId = "corr-403-" + role.replace('.', '-');
            mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.user("non-admin-" + role, role).tenant(OPTED_IN_TENANT.toString()).bearer())
                            .header(CorrelationIdFilter.HEADER, corrId))
                    .andExpect(status().isForbidden());
            assertThat(countAuditEntries()).isEqualTo(beforeAudits + 1L);
        }

        assertThat(documentStatus(documentId)).isEqualTo("EXECUTED");
        assertThat(ledgerCount(documentId)).isZero();

        List<Map<String, Object>> audits = auditEntriesFor(documentId);
        assertThat(audits).hasSize(roles.length);
        for (int i = 0; i < roles.length; i++) {
            Map<String, Object> row = audits.get(i);
            String expectedCorr = "corr-403-" + roles[i].replace('.', '-');
            assertThat(row.get("tenant_id")).isEqualTo(OPTED_IN_TENANT.toString());
            assertThat(row.get("aggregate_type")).isEqualTo("AmendmentDocument");
            assertThat(row.get("aggregate_id")).isEqualTo(documentId.toString());
            assertThat(row.get("principal")).isEqualTo("non-admin-" + roles[i]);
            assertThat(row.get("action")).isEqualTo("APPLY_REFUSED");
            assertThat(String.valueOf(row.get("details")))
                    .contains("reason=ROLE_FORBIDDEN")
                    .contains("correlationId=" + expectedCorr);
        }

        assertChainIntact();
    }

    @Test
    void anonymousRequestReturns401AndWritesZeroAuditEntries() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, "doc-creator");
        long beforeAudits = countAuditEntries();

        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(CorrelationIdFilter.HEADER, "corr-anon-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(result -> assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
                        .startsWith("Bearer"));

        assertThat(documentStatus(documentId)).isEqualTo("EXECUTED");
        assertThat(ledgerCount(documentId)).isZero();
        assertThat(countAuditEntries()).isEqualTo(beforeAudits);
        assertThat(auditEntriesFor(documentId)).isEmpty();
    }

    @Test
    void missingBlankOrMalformedTidReturns403TenantRequiredAndPersistsBc20Audit() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, "doc-creator");
        long beforeAudits = countAuditEntries();

        // Blank tid
        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin-blank", "Admin").tenant("").bearer())
                        .header(CorrelationIdFilter.HEADER, "corr-tid-blank"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        // Malformed non-UUID tid
        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin-bad", "Admin").tenant("not-a-uuid").bearer())
                        .header(CorrelationIdFilter.HEADER, "corr-tid-bad"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        // Missing tid claim entirely
        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .with(jwt().jwt(token -> token.subject("ops-admin-missing"))
                                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .header(CorrelationIdFilter.HEADER, "corr-tid-missing"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        assertThat(documentStatus(documentId)).isEqualTo("EXECUTED");
        assertThat(ledgerCount(documentId)).isZero();
        assertThat(countAuditEntries()).isEqualTo(beforeAudits + 3L);

        List<Map<String, Object>> audits = auditEntriesFor(documentId);
        assertThat(audits).hasSize(3);
        assertThat(audits).allSatisfy(row -> {
            assertThat(row.get("tenant_id")).isNull();
            assertThat(row.get("aggregate_type")).isEqualTo("AmendmentDocument");
            assertThat(row.get("action")).isEqualTo("APPLY_REFUSED");
            assertThat(String.valueOf(row.get("details"))).contains("reason=TENANT_REQUIRED");
        });
        assertThat(String.valueOf(audits.get(0).get("details"))).contains("correlationId=corr-tid-blank");
        assertThat(String.valueOf(audits.get(1).get("details"))).contains("correlationId=corr-tid-bad");
        assertThat(String.valueOf(audits.get(2).get("details"))).contains("correlationId=corr-tid-missing");

        assertChainIntact();
    }

    @Test
    void creatorCannotApplyEnforcesSodWithExactAndCaseTrimmedMatchAndDualAudit() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, "Doc-Creator");
        long beforeAudits = countAuditEntries();

        // Exact subject match
        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("Doc-Creator", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer())
                        .header(CorrelationIdFilter.HEADER, "corr-sod-exact"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CREATOR_CANNOT_APPLY"));

        // Trimmed, case-insensitive match
        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("  doc-creator  ", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer())
                        .header(CorrelationIdFilter.HEADER, "corr-sod-trim"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CREATOR_CANNOT_APPLY"));

        assertThat(documentStatus(documentId)).isEqualTo("EXECUTED");
        assertThat(ledgerCount(documentId)).isZero();
        assertThat(boundRatePeriodCount(documentId)).isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_application_units where document_id = ? and status = 'PENDING'",
                Long.class, documentId)).isEqualTo(2L);
        assertThat(eventCount(documentId, "APPLY_REFUSED", "CREATOR_CANNOT_APPLY")).isEqualTo(2L);
        assertThat(countAuditEntries()).isEqualTo(beforeAudits + 2L);

        List<Map<String, Object>> audits = auditEntriesFor(documentId);
        assertThat(audits).hasSize(2);
        assertThat(audits).allSatisfy(row -> {
            assertThat(row.get("tenant_id")).isEqualTo(OPTED_IN_TENANT.toString());
            assertThat(row.get("aggregate_type")).isEqualTo("AmendmentDocument");
            assertThat(row.get("action")).isEqualTo("APPLY_REFUSED");
            assertThat(String.valueOf(row.get("details"))).contains("reason=CREATOR_CANNOT_APPLY");
        });
        assertThat(String.valueOf(audits.get(0).get("details"))).contains("correlationId=corr-sod-exact");
        assertThat(String.valueOf(audits.get(1).get("details"))).contains("correlationId=corr-sod-trim");

        assertChainIntact();
    }

    @Test
    void crossTenantApplyReturns404WithDualAuditAndPreservesFullBc20HashChainIntegrity() throws Exception {
        UUID foreignDocumentId = UUID.randomUUID();
        seedTwoUnitDocument(NON_OPTED_IN_TENANT, foreignDocumentId, "doc-creator");
        long beforeAudits = countAuditEntries();

        mvc.perform(post(AmendmentAdminApplyController.PATH, foreignDocumentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer())
                        .header(CorrelationIdFilter.HEADER, "corr-cross-404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        assertThat(documentStatus(foreignDocumentId)).isEqualTo("EXECUTED");
        assertThat(ledgerCount(foreignDocumentId)).isZero();
        assertThat(eventCount(foreignDocumentId, "APPLY_REFUSED", "CROSS_TENANT")).isEqualTo(1L);
        assertThat(countAuditEntries()).isEqualTo(beforeAudits + 1L);

        List<Map<String, Object>> audits = auditEntriesFor(foreignDocumentId);
        assertThat(audits).hasSize(1);
        assertThat(audits.getFirst().get("aggregate_type")).isEqualTo("AmendmentDocument");
        assertThat(audits.getFirst().get("action")).isEqualTo("APPLY_REFUSED");
        assertThat(String.valueOf(audits.getFirst().get("details")))
                .contains("reason=CROSS_TENANT")
                .contains("correlationId=corr-cross-404");

        ChainIntegrityResult integrity = auditTrailService.verifyChainIntegrity();
        assertThat(integrity.intact()).isTrue();
        assertThat(integrity.entriesChecked()).isEqualTo(countAuditEntries()).isPositive();
    }

    private void assertChainIntact() {
        ChainIntegrityResult integrity = auditTrailService.verifyChainIntegrity();
        assertThat(integrity.intact()).isTrue();
        assertThat(integrity.entriesChecked()).isEqualTo(countAuditEntries());
    }

    private long countAuditEntries() {
        Long count = jdbc.queryForObject("select count(*) from audit_entries", Long.class);
        return count == null ? 0L : count;
    }

    private List<Map<String, Object>> auditEntriesFor(UUID documentId) {
        return jdbc.queryForList("""
                select tenant_id, aggregate_type, aggregate_id, principal, action, details
                from audit_entries
                where aggregate_id = ?
                order by id asc
                """, documentId.toString());
    }

    private String documentStatus(UUID documentId) {
        return jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, documentId);
    }

    private long ledgerCount(UUID documentId) {
        Long count = jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?", Long.class, documentId);
        return count == null ? 0L : count;
    }

    private long boundRatePeriodCount(UUID documentId) {
        Long count = jdbc.queryForObject(
                "select count(*) from subscription_rate_periods where amendment_document_line_id in "
                        + "(select id from amendment_document_lines where document_id = ?)",
                Long.class, documentId);
        return count == null ? 0L : count;
    }

    private long eventCount(UUID documentId, String eventType, String reasonCode) {
        Long count = jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and event_type = ? and reason_code = ?",
                Long.class, documentId, eventType, reasonCode);
        return count == null ? 0L : count;
    }

    private void seedTwoUnitDocument(UUID tenant, UUID documentId, String createdBy) {
        UUID firstSub = UUID.randomUUID();
        UUID secondSub = UUID.randomUUID();
        UUID contractId = UUID.randomUUID();
        UUID lifecycleId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.update("""
                    insert into contracts (id, tenant_id, contract_number, customer_account_id, term_model, start_date, end_date,
                        status, last_executed_seq, created_by)
                    values (?, ?, ?, ?, 'TERMED', '2026-01-01', '2026-12-31', 'ACTIVE', 1, ?)
                    """, contractId, tenant, "C-" + contractId, customer, createdBy);
            jdbc.update("""
                    insert into amendment_documents (
                        id, tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision, intent, initiation_trigger,
                        provisional_number, amendment_seq, amendment_number, document_kind, status, current_revision_no,
                        executed_revision_no, signature_policy, action_date, contract_effective_date, co_term_date, currency_code,
                        tcv_delta, arr_delta, one_time_total, credit_total, content_digest, evidence_class, created_by)
                    values (?, ?, ?, ?, 1, 'AMEND', 'MANUAL', ?, 1, ?, 'AMENDMENT', 'EXECUTED', 1, 1, 'NOT_REQUIRED',
                        '2026-06-01', '2026-06-01', '2026-12-31', 'USD', 0, 0, 0, 0, ?, 'STANDARD', ?)
                    """, documentId, tenant, contractId, lifecycleId, "P-" + documentId, "C-A001", HASH, createdBy);
            jdbc.update("""
                    insert into amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision, target_quote_id, content_digest,
                        inputs_snapshot_ref, status_at_close, created_by)
                    values (?, 1, ?, 1, ?, ?, 'snapshot', 'EXECUTED', ?)
                    """, documentId, tenant, quoteId, HASH, createdBy);
            for (UUID sub : List.of(firstSub, secondSub)) {
                jdbc.update("""
                        insert into subscriptions (uuid, subscription_number, customer_id, quote_id, status, plan_name,
                            start_date, end_date, commercial_revision, customer_account_id, contract_id, tenant_id, created_by)
                        values (?, ?, ?, ?, 'ACTIVE', 'Plan', '2026-01-01', '2026-12-31', 0, ?, ?, ?, ?)
                        """, sub.toString(), "SUB-" + sub, sub.toString(), "Q-" + sub, customer, contractId, tenant, createdBy);
            }
            int unitNo = 1;
            for (UUID sub : List.of(firstSub, secondSub)) {
                jdbc.update("""
                        insert into amendment_application_units (
                            document_id, unit_no, tenant_id, dependency_order, target_type, target_ref,
                            observed_commercial_revision, status, created_by)
                        values (?, ?, ?, ?, 'SUBSCRIPTION', ?, 0, 'PENDING', ?)
                        """, documentId, unitNo, tenant, unitNo, sub.toString(), createdBy);
                jdbc.update("""
                        insert into amendment_document_lines (
                            id, tenant_id, document_id, revision_no, line_no, change_line_ref, action_code, business_category,
                            apply_target_type, target_subscription_id, quantity_semantics, start_qty, delta_qty, end_qty,
                            effective_from, effective_to, charge_type, price_as_of, product_external_id, pricebook_version,
                            configuration_hash, policy_slot, application_unit_no, created_by)
                        values (?, ?, ?, 1, ?, ?, 'ADD', 'UPSELL', 'SUBSCRIPTION', ?, 'ABSOLUTE', 0, 1, 1,
                            '2026-06-01', '2026-12-31', 'RECURRING', 'EFFECTIVE_DATE', 'prod', 'pb-1', ?, 'AMENDMENT', ?, ?)
                        """, UUID.randomUUID(), tenant, documentId, unitNo, UUID.randomUUID(), sub, HASH, unitNo, createdBy);
                unitNo++;
            }
        });
    }
}
