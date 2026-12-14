package com.opencrm.contract.documents.apply;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.repository.documents.AmendmentApplicationUnitRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * PostgreSQL 16 integration proof for both halves of DEF-582-1:
 * Part 1: locked refresh inside unitTransaction eliminates OSIV stale-read window.
 * Part 2: [BLOCKED, DIGEST_CONFLICT] crash-resume parity transitions cleanly to APPLY_BLOCKED (HTTP 200),
 * while zero prior committed units still refuses HTTP 409 DIGEST_CONFLICT.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.security.mode=dev",
        "opencrm.amendment.s4.enabled=true",
        "opencrm.amendment.routing.document-path-tenants=aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
})
class Def5821CrashResumeIntegrationTest {

    private static final UUID OPTED_IN_TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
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
    private DocumentApplyOrchestrator orchestrator;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AmendmentDocumentRepository documents;

    @Autowired
    private AmendmentApplicationUnitRepository units;

    @Autowired
    private DocumentApplyGateway gateway;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private WebApplicationContext webContext;

    private MockMvc mvc;

    @BeforeEach
    void setupMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void def5821CrashResumeAfterBlockedUnitAndUnitTwoDigestConflictReturns200ApplyBlocked() throws Exception {
        UUID documentId = UUID.randomUUID();
        UUID firstSub = UUID.randomUUID();
        UUID secondSub = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, firstSub, secondSub);

        ApplyCommand command = new ApplyCommand(documentId, OPTED_IN_TENANT, "quote-service",
                "ROLE_INTERNAL_INVOKE", "corr-def5821", Map.of());
        markUnitOneBlockedWithValidEvidence(documentId, command);
        insertConflictingLedger(OPTED_IN_TENANT, documentId, 2);

        // Simulate OSIV holding a stale PENDING EntityManager view across REQUIRES_NEW calls
        var staleEm = entityManagerFactory.createEntityManager();
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(staleEm));
        try {
            mvc.perform(post("/internal/v1/amendments/{id}:apply", documentId)
                            .with(jwt().jwt(token -> token.subject("quote-service")
                                            .claim("tid", OPTED_IN_TENANT.toString()))
                                    .authorities(new SimpleGrantedAuthority("ROLE_INTERNAL_INVOKE"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.documentId").value(documentId.toString()))
                    .andExpect(jsonPath("$.data.status").value("APPLY_BLOCKED"))
                    .andExpect(jsonPath("$.data.replayed").value(false))
                    .andExpect(jsonPath("$.data.unitOutcomes.length()").value(2))
                    .andExpect(jsonPath("$.data.unitOutcomes[0].unitId").value(1))
                    .andExpect(jsonPath("$.data.unitOutcomes[0].outcome").value("BLOCKED"))
                    .andExpect(jsonPath("$.data.unitOutcomes[0].reason").value("V3"))
                    .andExpect(jsonPath("$.data.unitOutcomes[1].unitId").value(2))
                    .andExpect(jsonPath("$.data.unitOutcomes[1].outcome").value("BLOCKED"))
                    .andExpect(jsonPath("$.data.unitOutcomes[1].reason").value("DIGEST_CONFLICT"));
        } finally {
            TransactionSynchronizationManager.unbindResource(entityManagerFactory);
            staleEm.close();
        }

        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, documentId))
                .isEqualTo("APPLY_BLOCKED");
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_application_units where document_id = ? and status = 'BLOCKED'",
                Long.class, documentId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_document_events where document_id = ? and event_type = ?",
                Long.class, documentId, DocumentApplyOrchestrator.EVENT_DOCUMENT_BLOCKED))
                .isEqualTo(1L);

        // Idempotent replay stays 200 APPLY_BLOCKED replayed=true
        ApplyResult replay = orchestrator.apply(command);
        assertThat(replay.status()).isEqualTo(AmendmentDocumentStatus.APPLY_BLOCKED);
        assertThat(replay.replayed()).isTrue();
    }

    @Test
    void def5821ZeroPriorCommittedUnitsStillRefuses409DigestConflictAndLeavesExecuted() {
        UUID documentId = UUID.randomUUID();
        seedTwoUnitDocument(OPTED_IN_TENANT, documentId, UUID.randomUUID(), UUID.randomUUID());
        insertConflictingLedger(OPTED_IN_TENANT, documentId, 1);

        ApplyCommand command = new ApplyCommand(documentId, OPTED_IN_TENANT, "quote-service",
                "ROLE_INTERNAL_INVOKE", "corr-def5821-zero", Map.of());

        assertThatThrownBy(() -> orchestrator.apply(command))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("DIGEST_CONFLICT");
                });
        assertThat(jdbc.queryForObject(
                "select status from amendment_documents where id = ?", String.class, documentId))
                .isEqualTo("EXECUTED");
        assertThat(jdbc.queryForObject(
                "select count(*) from amendment_application_units where document_id = ? and status = 'PENDING'",
                Long.class, documentId))
                .isEqualTo(2L);
    }

    private void markUnitOneBlockedWithValidEvidence(UUID documentId, ApplyCommand command) {
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            AmendmentDocument doc = documents.findById(documentId).orElseThrow();
            var unit1 = units.findByDocumentIdOrderByDependencyOrderAscUnitNoAsc(documentId).stream()
                    .filter(u -> u.getUnitNo() == 1)
                    .findFirst()
                    .orElseThrow();
            List<ApplyLine> lines = gateway.lines(documentId, doc.getCurrentRevisionNo()).stream()
                    .filter(l -> l.unitNo() == 1)
                    .toList();
            String digest = DocumentApplyDigest.unitDigest(documentId, unit1, lines);
            String fingerprint = DocumentApplyOrchestrator.pinFingerprint(doc, unit1, command);
            jdbc.update("""
                    update amendment_application_units
                    set status = 'BLOCKED',
                        block_reason = 'V3',
                        apply_key_digest = ?,
                        attempt_revision_no = ?,
                        attempt_pin_fingerprint = ?
                    where document_id = ? and unit_no = 1
                    """, digest, doc.getCurrentRevisionNo(), fingerprint, documentId);
        });
    }

    private void insertConflictingLedger(UUID tenant, UUID documentId, int unitNo) {
        jdbc.update("""
                insert into document_apply_ledger (tenant_id, document_id, unit_no, apply_key_digest, created_by)
                values (?, ?, ?, ?, 'earlier')
                """, tenant, documentId, unitNo, "cd".repeat(32));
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
