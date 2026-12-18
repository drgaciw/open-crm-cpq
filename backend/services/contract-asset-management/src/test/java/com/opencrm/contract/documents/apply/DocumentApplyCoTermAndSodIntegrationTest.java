package com.opencrm.contract.documents.apply;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.ChainIntegrityResult;
import com.opencrm.common.web.CorrelationIdFilter;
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

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end PostgreSQL 16 + full Spring Security integration proof for DEC-015 / Wave 12 W12.3:
 * <ul>
 *   <li>{@code ADD} {@code CO_TERM_MISMATCH} on bounded ({@code TERMED}) contracts and {@code V1_15} idempotent replay</li>
 *   <li>{@code ADD} matching bounded {@code TERMED} contract {@code end_date}</li>
 *   <li>{@code ADD} on {@code EVERGREEN} contract ({@code end_date IS NULL}) with zero false {@code CO_TERM_MISMATCH}</li>
 *   <li>Admin {@code CREATOR_CANNOT_APPLY} (HTTP 403 + dual durable audit) vs {@code Internal.Invoke} creator-exemption</li>
 *   <li>BC-20 append-only {@code audit_entries} hash-chain integrity via {@link AuditTrailService#verifyChainIntegrity()}</li>
 * </ul>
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
class DocumentApplyCoTermAndSodIntegrationTest {

    private static final UUID OPTED_IN_TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final String HASH = "cd".repeat(32);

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
    private DocumentApplyGateway gateway;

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
    void addCoTermMismatchOnTermedContractBlocksUnitAndReplaysIdempotently() throws Exception {
        SeededAmendment seeded = seedSingleAddDocument(
                "TERMED",
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 9, 30),
                "amendment-author");

        // First apply: ADD effective_to (2026-09-30) != contracts.end_date (2026-12-31) -> APPLY_BLOCKED / CO_TERM_MISMATCH
        mvc.perform(post(AmendmentAdminApplyController.PATH, seeded.documentId())
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(seeded.documentId().toString()))
                .andExpect(jsonPath("$.data.status").value("APPLY_BLOCKED"))
                .andExpect(jsonPath("$.data.replayed").value(false))
                .andExpect(jsonPath("$.data.unitOutcomes.length()").value(1))
                .andExpect(jsonPath("$.data.unitOutcomes[0].unitId").value(1))
                .andExpect(jsonPath("$.data.unitOutcomes[0].outcome").value("BLOCKED"))
                .andExpect(jsonPath("$.data.unitOutcomes[0].reason").value("CO_TERM_MISMATCH"));

        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, seeded.documentId()))
                .isEqualTo("APPLY_BLOCKED");
        Map<String, Object> unitRow = jdbc.queryForMap(
                "select status, block_reason from amendment_application_units where document_id = ? and unit_no = 1",
                seeded.documentId());
        assertThat(unitRow.get("status")).isEqualTo("BLOCKED");
        assertThat(unitRow.get("block_reason")).isEqualTo("CO_TERM_MISMATCH");
        assertThat(jdbc.queryForObject(
                "select count(*) from subscription_rate_periods where amendment_document_line_id = ?",
                Long.class, seeded.lineId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?",
                Long.class, seeded.documentId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and event_type = ? and reason_code = 'CO_TERM_MISMATCH'",
                Long.class, seeded.documentId(), DocumentApplyOrchestrator.EVENT_UNIT_BLOCKED))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and event_type = ?",
                Long.class, seeded.documentId(), DocumentApplyOrchestrator.EVENT_DOCUMENT_BLOCKED))
                .isEqualTo(1L);

        // V1_15 idempotent replay: stays 200 APPLY_BLOCKED with replayed=true, preserves CO_TERM_MISMATCH, zero extra writes
        mvc.perform(post(AmendmentAdminApplyController.PATH, seeded.documentId())
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(seeded.documentId().toString()))
                .andExpect(jsonPath("$.data.status").value("APPLY_BLOCKED"))
                .andExpect(jsonPath("$.data.replayed").value(true))
                .andExpect(jsonPath("$.data.unitOutcomes.length()").value(1))
                .andExpect(jsonPath("$.data.unitOutcomes[0].unitId").value(1))
                .andExpect(jsonPath("$.data.unitOutcomes[0].outcome").value("BLOCKED"))
                .andExpect(jsonPath("$.data.unitOutcomes[0].reason").value("CO_TERM_MISMATCH"));

        assertThat(jdbc.queryForObject(
                "select count(*) from subscription_rate_periods where amendment_document_line_id = ?",
                Long.class, seeded.lineId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?",
                Long.class, seeded.documentId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and event_type = ? and reason_code = 'CO_TERM_MISMATCH'",
                Long.class, seeded.documentId(), DocumentApplyOrchestrator.EVENT_UNIT_BLOCKED))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and event_type = ?",
                Long.class, seeded.documentId(), DocumentApplyOrchestrator.EVENT_DOCUMENT_BLOCKED))
                .isEqualTo(1L);
    }

    @Test
    void addMatchingTermedContractEndDateAppliesCleanly() throws Exception {
        SeededAmendment seeded = seedSingleAddDocument(
                "TERMED",
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 12, 31),
                "amendment-author");

        assertThat(gateway.contractEndDate(seeded.contractId())).contains(LocalDate.of(2026, 12, 31));

        mvc.perform(post(AmendmentAdminApplyController.PATH, seeded.documentId())
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(seeded.documentId().toString()))
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.replayed").value(false));

        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, seeded.documentId()))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "select status from amendment_application_units where document_id = ? and unit_no = 1",
                String.class, seeded.documentId()))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?",
                Long.class, seeded.documentId()))
                .isEqualTo(1L);

        Map<String, Object> period = jdbc.queryForMap("""
                select start_date, end_date, revision_no
                from subscription_rate_periods
                where amendment_document_line_id = ?
                """, seeded.lineId());
        assertThat(period.get("start_date").toString()).isEqualTo("2026-06-01");
        assertThat(period.get("end_date").toString()).isEqualTo("2026-12-31");
        assertThat(((Number) period.get("revision_no")).intValue()).isEqualTo(1);
    }

    @Test
    void addOnEvergreenContractAppliesCleanlyWithoutFalseCoTermMismatch() throws Exception {
        SeededAmendment seeded = seedSingleAddDocument(
                "EVERGREEN",
                null,
                LocalDate.of(2027, 6, 30),
                "amendment-author");

        // Confirm JdbcDocumentApplyGateway.contractEndDate returns Optional.empty() for EVERGREEN (end_date IS NULL)
        assertThat(gateway.contractEndDate(seeded.contractId())).isEmpty();

        mvc.perform(post(AmendmentAdminApplyController.PATH, seeded.documentId())
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("ops-admin", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(seeded.documentId().toString()))
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.replayed").value(false));

        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, seeded.documentId()))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?",
                Long.class, seeded.documentId()))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and reason_code = 'CO_TERM_MISMATCH'",
                Long.class, seeded.documentId()))
                .isZero();

        Map<String, Object> period = jdbc.queryForMap("""
                select start_date, end_date, revision_no
                from subscription_rate_periods
                where amendment_document_line_id = ?
                """, seeded.lineId());
        assertThat(period.get("start_date").toString()).isEqualTo("2026-06-01");
        assertThat(period.get("end_date").toString()).isEqualTo("2027-06-30");
        assertThat(((Number) period.get("revision_no")).intValue()).isEqualTo(1);
    }

    @Test
    void adminCreatorCannotApplyFailsClosed403WithDualAuditThenInternalInvokeSameActorSucceeds() throws Exception {
        SeededAmendment seeded = seedSingleAddDocument(
                "TERMED",
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 12, 31),
                "service-actor");

        // Admin endpoint enforces creator separation (enforceCreatorSeparation = true) -> 403 CREATOR_CANNOT_APPLY
        mvc.perform(post(AmendmentAdminApplyController.PATH, seeded.documentId())
                        .header(CorrelationIdFilter.HEADER, "corr-sod-admin-refusal")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("service-actor", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CREATOR_CANNOT_APPLY"));

        // Zero apply mutations: document remains EXECUTED, unit remains PENDING, 0 ledger rows, 0 rate periods
        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, seeded.documentId()))
                .isEqualTo("EXECUTED");
        assertThat(jdbc.queryForObject(
                "select status from amendment_application_units where document_id = ? and unit_no = 1",
                String.class, seeded.documentId()))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?",
                Long.class, seeded.documentId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from subscription_rate_periods where amendment_document_line_id = ?",
                Long.class, seeded.lineId()))
                .isZero();

        // Durable dual audit: amendment_document_events + append-only BC-20 audit_entries
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and event_type = ? and reason_code = 'CREATOR_CANNOT_APPLY'",
                Long.class, seeded.documentId(), DocumentApplyOrchestrator.EVENT_REFUSED))
                .isEqualTo(1L);

        Map<String, Object> auditRow = jdbc.queryForMap("""
                select tenant_id, aggregate_type, aggregate_id, principal, action, details
                from audit_entries
                where aggregate_type = 'AmendmentDocument' and aggregate_id = ?
                """, seeded.documentId().toString());
        assertThat(auditRow.get("tenant_id")).isEqualTo(OPTED_IN_TENANT.toString());
        assertThat(auditRow.get("principal")).isEqualTo("service-actor");
        assertThat(auditRow.get("action")).isEqualTo(DocumentApplyOrchestrator.EVENT_REFUSED);
        assertThat(auditRow.get("details").toString())
                .contains("reason=CREATOR_CANNOT_APPLY")
                .contains("correlationId=corr-sod-admin-refusal");

        // Internal service-to-service endpoint remains creator-exempt (enforceCreatorSeparation = false) -> 200 APPLIED
        mvc.perform(post(DocumentApplyController.PATH, seeded.documentId())
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("service-actor", "Internal.Invoke")
                                        .tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(seeded.documentId().toString()))
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.replayed").value(false));

        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, seeded.documentId()))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "select status from amendment_application_units where document_id = ? and unit_no = 1",
                String.class, seeded.documentId()))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "select count(*) from document_apply_ledger where document_id = ?",
                Long.class, seeded.documentId()))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from subscription_rate_periods where amendment_document_line_id = ?",
                Long.class, seeded.lineId()))
                .isEqualTo(1L);

        // Prior append-only audit entry remains intact and BC-20 hash chain verifies cleanly
        assertThat(jdbc.queryForObject(
                "select count(*) from audit_entries where aggregate_type = 'AmendmentDocument' and aggregate_id = ? and action = ?",
                Long.class, seeded.documentId().toString(), DocumentApplyOrchestrator.EVENT_REFUSED))
                .isEqualTo(1L);

        ChainIntegrityResult integrity = auditTrailService.verifyChainIntegrity();
        assertThat(integrity.intact()).isTrue();
        assertThat(integrity.entriesChecked()).isGreaterThanOrEqualTo(1L);
        assertThat(integrity.brokenAtEntryId()).isNull();
        assertThat(integrity.reason()).isNull();
    }

    @Test
    void bc20AuditHashChainRemainsIntactAcrossMultipleRefusals() throws Exception {
        long countBefore = jdbc.queryForObject("select count(*) from audit_entries", Long.class);

        SeededAmendment first = seedSingleAddDocument(
                "TERMED", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 31), "same-creator-a");
        SeededAmendment second = seedSingleAddDocument(
                "TERMED", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 31), "same-creator-b");

        mvc.perform(post(AmendmentAdminApplyController.PATH, first.documentId())
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("same-creator-a", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CREATOR_CANNOT_APPLY"));

        mvc.perform(post(AmendmentAdminApplyController.PATH, second.documentId())
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("same-creator-b", "Admin").tenant(OPTED_IN_TENANT.toString()).bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CREATOR_CANNOT_APPLY"));

        long countAfter = jdbc.queryForObject("select count(*) from audit_entries", Long.class);
        assertThat(countAfter).isEqualTo(countBefore + 2L);

        ChainIntegrityResult integrity = auditTrailService.verifyChainIntegrity();
        assertThat(integrity.intact()).isTrue();
        assertThat(integrity.entriesChecked()).isEqualTo(countAfter);
        assertThat(integrity.brokenAtEntryId()).isNull();
        assertThat(integrity.reason()).isNull();
    }

    private SeededAmendment seedSingleAddDocument(
            String termModel,
            LocalDate contractEndDate,
            LocalDate lineEffectiveTo,
            String createdBy) {
        UUID contractId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        UUID lifecycleId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID subscriptionUuid = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        LocalDate subscriptionEndDate = contractEndDate != null ? contractEndDate : lineEffectiveTo;

        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.update("""
                    insert into contracts (id, tenant_id, contract_number, customer_account_id, term_model, start_date, end_date,
                        status, last_executed_seq, created_by)
                    values (?, ?, ?, ?, ?, '2026-01-01', ?, 'ACTIVE', 1, ?)
                    """, contractId, OPTED_IN_TENANT, "C-" + contractId, customer, termModel, contractEndDate, createdBy);
            jdbc.update("""
                    insert into amendment_documents (
                        id, tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision, intent, initiation_trigger,
                        provisional_number, amendment_seq, amendment_number, document_kind, status, current_revision_no,
                        executed_revision_no, signature_policy, action_date, contract_effective_date, co_term_date, currency_code,
                        tcv_delta, arr_delta, one_time_total, credit_total, content_digest, evidence_class, created_by)
                    values (?, ?, ?, ?, 1, 'AMEND', 'MANUAL', ?, 1, ?, 'AMENDMENT', 'EXECUTED', 1, 1, 'NOT_REQUIRED',
                        '2026-06-01', '2026-06-01', ?, 'USD', 0, 0, 0, 0, ?, 'STANDARD', ?)
                    """, documentId, OPTED_IN_TENANT, contractId, lifecycleId, "P-" + documentId, "C-A001",
                    contractEndDate, HASH, createdBy);
            jdbc.update("""
                    insert into amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision, target_quote_id, content_digest,
                        inputs_snapshot_ref, status_at_close, created_by)
                    values (?, 1, ?, 1, ?, ?, 'snapshot', 'EXECUTED', ?)
                    """, documentId, OPTED_IN_TENANT, quoteId, HASH, createdBy);
            jdbc.update("""
                    insert into subscriptions (uuid, subscription_number, customer_id, quote_id, status, plan_name,
                        start_date, end_date, commercial_revision, customer_account_id, contract_id, tenant_id, created_by)
                    values (?, ?, ?, ?, 'ACTIVE', 'Plan', '2026-01-01', ?, 0, ?, ?, ?, ?)
                    """, subscriptionUuid.toString(), "SUB-" + subscriptionUuid, subscriptionUuid.toString(),
                    "Q-" + subscriptionUuid, subscriptionEndDate, customer, contractId, OPTED_IN_TENANT, createdBy);
            jdbc.update("""
                    insert into amendment_application_units (
                        document_id, unit_no, tenant_id, dependency_order, target_type, target_ref,
                        observed_commercial_revision, status, created_by)
                    values (?, 1, ?, 1, 'SUBSCRIPTION', ?, 0, 'PENDING', ?)
                    """, documentId, OPTED_IN_TENANT, subscriptionUuid.toString(), createdBy);
            jdbc.update("""
                    insert into amendment_document_lines (
                        id, tenant_id, document_id, revision_no, line_no, change_line_ref, action_code, business_category,
                        apply_target_type, target_subscription_id, quantity_semantics, start_qty, delta_qty, end_qty,
                        effective_from, effective_to, charge_type, price_as_of, product_external_id, pricebook_version,
                        configuration_hash, policy_slot, application_unit_no, created_by)
                    values (?, ?, ?, 1, 1, ?, 'ADD', 'UPSELL', 'SUBSCRIPTION', ?, 'ABSOLUTE', 0, 1, 1,
                        '2026-06-01', ?, 'RECURRING', 'EFFECTIVE_DATE', 'prod', 'pb-1', ?, 'AMENDMENT', 1, ?)
                    """, lineId, OPTED_IN_TENANT, documentId, UUID.randomUUID(), subscriptionUuid, lineEffectiveTo,
                    HASH, createdBy);
        });

        return new SeededAmendment(contractId, documentId, subscriptionUuid, lineId);
    }

    private record SeededAmendment(UUID contractId, UUID documentId, UUID subscriptionUuid, UUID lineId) {
    }
}
