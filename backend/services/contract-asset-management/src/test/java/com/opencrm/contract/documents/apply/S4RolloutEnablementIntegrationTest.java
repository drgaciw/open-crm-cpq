package com.opencrm.contract.documents.apply;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.controller.AmendmentAdminApplyController;
import com.opencrm.contract.controller.DocumentApplyController;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end PostgreSQL 16 + full Spring Security integration proof for DRG-625 (per-tenant S4 opt-in
 * readiness) and DRG-628 (role-gated Admin apply endpoint, missing tid 403, cross-tenant 404).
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
class S4RolloutEnablementIntegrationTest {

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

    private MockMvc mvc;

    @BeforeEach
    void setupMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void optedInTenantAppliesThroughAdminEndpointAndPersistsAppliedOutcome() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, UUID.randomUUID(), UUID.randomUUID());

        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(documentId.toString()))
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.replayed").value(false));

        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, documentId))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?", Long.class, documentId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select count(*) from subscription_rate_periods where amendment_document_line_id in "
                        + "(select id from amendment_document_lines where document_id = ?)",
                Long.class, documentId))
                .isEqualTo(2L);
    }

    @Test
    void nonOptedInTenantFailsClosedWith503AssetLifecycleHoldAndZeroWrites() throws Exception {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(NON_OPTED_IN_TENANT, documentId, UUID.randomUUID(), UUID.randomUUID());

        mvc.perform(post(AmendmentAdminApplyController.PATH, documentId)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(NON_OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("ASSET_LIFECYCLE_HOLD"));

        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, documentId))
                .isEqualTo("EXECUTED");
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?", Long.class, documentId))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and reason_code = 'ASSET_LIFECYCLE_HOLD'",
                Long.class, documentId))
                .isEqualTo(1L);
    }

    @Test
    void adminEndpointEnforcesRbacMissingTidAndCrossTenant404EndToEnd() throws Exception {
        UUID nonOptedDoc = UUID.randomUUID();
        seedTwoUnitDocument(NON_OPTED_IN_TENANT, nonOptedDoc, UUID.randomUUID(), UUID.randomUUID());

        // Non-Admin roles rejected 403
        for (String role : new String[] {"CPQ.User", "DealDesk", "Internal.Invoke"}) {
            mvc.perform(post(AmendmentAdminApplyController.PATH, nonOptedDoc)
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.user("user-1", role).tenant(OPTED_IN_TENANT.toString()).bearer()))
                    .andExpect(status().isForbidden());
        }

        // Missing/blank tid rejected 403 TENANT_REQUIRED
        mvc.perform(post(AmendmentAdminApplyController.PATH, nonOptedDoc)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant("").bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        // Opted-in Admin calling on another tenant's amendment -> 404 RESOURCE_NOT_FOUND + CROSS_TENANT audit
        mvc.perform(post(AmendmentAdminApplyController.PATH, nonOptedDoc)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and reason_code = 'CROSS_TENANT'",
                Long.class, nonOptedDoc))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?", Long.class, nonOptedDoc))
                .isZero();

        // Admin cannot access internal endpoint
        mvc.perform(post(DocumentApplyController.PATH, nonOptedDoc)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isForbidden());
    }

    private void seedTwoUnitDocument(UUID tenant, UUID documentId, UUID firstSub, UUID secondSub) {
        UUID contractId = UUID.randomUUID();
        UUID lifecycleId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.update("""
                    insert into contracts (id, tenant_id, contract_number, customer_account_id, term_model, start_date, end_date,
                        status, last_executed_seq, created_by)
                    values (?, ?, ?, ?, 'TERMED', '2026-01-01', '2026-12-31', 'ACTIVE', 1, 'test')
                    """, contractId, tenant, "C-" + contractId, customer);
            jdbc.update("""
                    insert into amendment_documents (
                        id, tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision, intent, initiation_trigger,
                        provisional_number, amendment_seq, amendment_number, document_kind, status, current_revision_no,
                        executed_revision_no, signature_policy, action_date, contract_effective_date, co_term_date, currency_code,
                        tcv_delta, arr_delta, one_time_total, credit_total, content_digest, evidence_class, created_by)
                    values (?, ?, ?, ?, 1, 'AMEND', 'MANUAL', ?, 1, ?, 'AMENDMENT', 'EXECUTED', 1, 1, 'NOT_REQUIRED',
                        '2026-06-01', '2026-06-01', '2026-12-31', 'USD', 0, 0, 0, 0, ?, 'STANDARD', 'test')
                    """, documentId, tenant, contractId, lifecycleId, "P-" + documentId, "C-A001", HASH);
            jdbc.update("""
                    insert into amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision, target_quote_id, content_digest,
                        inputs_snapshot_ref, status_at_close, created_by)
                    values (?, 1, ?, 1, ?, ?, 'snapshot', 'EXECUTED', 'test')
                    """, documentId, tenant, quoteId, HASH);
            for (UUID sub : List.of(firstSub, secondSub)) {
                jdbc.update("""
                        insert into subscriptions (uuid, subscription_number, customer_id, quote_id, status, plan_name,
                            start_date, end_date, commercial_revision, customer_account_id, contract_id, tenant_id, created_by)
                        values (?, ?, ?, ?, 'ACTIVE', 'Plan', '2026-01-01', '2026-12-31', 0, ?, ?, ?, 'test')
                        """, sub.toString(), "SUB-" + sub, sub.toString(), "Q-" + sub, customer, contractId, tenant);
            }
            int unitNo = 1;
            for (UUID sub : List.of(firstSub, secondSub)) {
                jdbc.update("""
                        insert into amendment_application_units (
                            document_id, unit_no, tenant_id, dependency_order, target_type, target_ref,
                            observed_commercial_revision, status, created_by)
                        values (?, ?, ?, ?, 'SUBSCRIPTION', ?, 0, 'PENDING', 'test')
                        """, documentId, unitNo, tenant, unitNo, sub.toString());
                jdbc.update("""
                        insert into amendment_document_lines (
                            id, tenant_id, document_id, revision_no, line_no, change_line_ref, action_code, business_category,
                            apply_target_type, target_subscription_id, quantity_semantics, start_qty, delta_qty, end_qty,
                            effective_from, effective_to, charge_type, price_as_of, product_external_id, pricebook_version,
                            configuration_hash, policy_slot, application_unit_no, created_by)
                        values (?, ?, ?, 1, ?, ?, 'ADD', 'UPSELL', 'SUBSCRIPTION', ?, 'ABSOLUTE', 0, 1, 1,
                            '2026-06-01', '2026-12-31', 'RECURRING', 'EFFECTIVE_DATE', 'prod', 'pb-1', ?, 'AMENDMENT', ?, 'test')
                        """, UUID.randomUUID(), tenant, documentId, unitNo, UUID.randomUUID(), sub, HASH, unitNo);
                unitNo++;
            }
        });
    }
}
