package com.opencrm.contract.documents.dryrun;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-551 Docker PostgreSQL 16 zero-write proof (OQ-551-14): snapshots {@code COUNT(*)} across all
 * 10 CAM tables plus {@code outbox_events} and {@code audit_entries}, executes both dry-run preview
 * modes and the reversibility check over real RS256 MockMvc, and asserts exact zero delta across
 * every single table.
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
@DisplayName("DRG-551 PostgreSQL 16 zero-write dry-run & reversibility IT (12-table count invariance)")
class LifecycleDryRunZeroWriteIntegrationTest {

    private static final List<String> MONITORED_TABLES = List.of(
            "contracts",
            "contract_lines",
            "subscriptions",
            "subscription_rate_periods",
            "amendment_documents",
            "amendment_document_revisions",
            "amendment_document_lines",
            "amendment_application_units",
            "amendment_document_events",
            "document_apply_ledger",
            "outbox_events",
            "audit_entries"
    );

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    @Autowired WebApplicationContext context;
    @Autowired ContractHeaderRepository contracts;
    @Autowired SubscriptionRepository subscriptions;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    @DisplayName("POST /preview (both modes) and GET /reversibility/{id} produce exact zero row delta across all 12 tables")
    void zeroRowDeltaAcrossAllTenCamTablesPlusOutboxAndAudit() throws Exception {
        UUID customerAccountId = UUID.randomUUID();
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-551-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(customerAccountId)
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("it-seed")
                        .build()));

        Subscription sub = new TransactionTemplate(transactions).execute(_ -> {
            Subscription saved = subscriptions.saveAndFlush(Subscription.builder()
                    .subscriptionNumber("SUB-551-" + UUID.randomUUID().toString().substring(0, 6))
                    .tenantId(TENANT_A)
                    .customerId("CUST-551")
                    .customerAccountId(customerAccountId)
                    .quoteId("Q-551")
                    .status(SubscriptionStatus.ACTIVE)
                    .planName("Enterprise")
                    .startDate(LocalDate.of(2026, 1, 1))
                    .endDate(LocalDate.of(2026, 12, 31))
                    .mrr(new BigDecimal("1000.00"))
                    .arr(new BigDecimal("12000.00"))
                    .currencyCode("USD")
                    .commercialRevision(2L)
                    .build());
            jdbc.update("UPDATE subscriptions SET contract_id = ? WHERE id = ?", contract.getId(), saved.getId());
            return saved;
        });

        UUID executedDocId = seedAmendmentDocument(TENANT_A, contract.getId(), "EXECUTED", 1);
        UUID draftDocId = seedAmendmentDocument(TENANT_A, contract.getId(), "DRAFT", null);

        // Snapshot exact row counts across all 10 CAM tables + outbox_events + audit_entries BEFORE dry-run calls
        Map<String, Long> beforeCounts = snapshotTableCounts();

        String repToken = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();

        // 1. POST /preview (LIFECYCLE_CHANGE_PREVIEW)
        String previewBody = """
                {
                  "mode": "LIFECYCLE_CHANGE_PREVIEW",
                  "contractId": "%s",
                  "subscriptionId": %d,
                  "expectedCommercialRevision": 2,
                  "pricebookVersion": "pb-10-v4",
                  "policyVersion": "pol-v2"
                }
                """.formatted(contract.getId(), sub.getId());

        mvc.perform(post(LifecycleDryRunController.PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, repToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(previewBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dryRun").value(true))
                .andExpect(jsonPath("$.data.persisted").value(false))
                .andExpect(jsonPath("$.data.confirmedPrice").value(false))
                .andExpect(jsonPath("$.data.observedCommercialRevision").value(2))
                .andExpect(jsonPath("$.data.projectedCommercialRevision").value(3))
                .andExpect(jsonPath("$.data.applyOutcome").value("WOULD_APPLY"))
                .andExpect(jsonPath("$.data.audit.chainAppended").value(false))
                .andExpect(jsonPath("$.data.audit.outboxStaged").value(false))
                .andExpect(jsonPath("$.data.audit.reason").value("NO_DOCUMENT_CHAIN_ROW"));

        // 2. POST /preview (TRUE_UP_SNAPSHOT)
        String trueUpBody = """
                {
                  "mode": "TRUE_UP_SNAPSHOT",
                  "contractId": "%s",
                  "subscriptionId": %d,
                  "expectedCommercialRevision": 2,
                  "trueUp": {
                    "metricCode": "CORES",
                    "committedQuantity": 64,
                    "measuredQuantity": 80,
                    "unitRate": 2500.00,
                    "currencyCode": "USD"
                  }
                }
                """.formatted(contract.getId(), sub.getId());

        mvc.perform(post(LifecycleDryRunController.PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, repToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trueUpBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mode").value("TRUE_UP_SNAPSHOT"))
                .andExpect(jsonPath("$.data.trueUp.overageQuantity").value(16))
                .andExpect(jsonPath("$.data.trueUp.estimatedCharge").value(40000.00));

        // 3. GET /reversibility/{id} for DRAFT and EXECUTED documents
        mvc.perform(get(LifecycleDryRunController.PATH + "/reversibility/" + draftDocId)
                        .header(HttpHeaders.AUTHORIZATION, repToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remedy").value("REMEDY_NEW_REVISION"))
                .andExpect(jsonPath("$.data.reversibleInPlace").value(true));

        mvc.perform(get(LifecycleDryRunController.PATH + "/reversibility/" + executedDocId)
                        .header(HttpHeaders.AUTHORIZATION, repToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remedy").value("REMEDY_CORRECTING_AMENDMENT"))
                .andExpect(jsonPath("$.data.reversibleInPlace").value(false))
                .andExpect(jsonPath("$.data.voidAllowed").value(false))
                .andExpect(jsonPath("$.data.deleteAllowed").value(false))
                .andExpect(jsonPath("$.data.ratePeriodRewriteAllowed").value(false));

        // Re-snapshot all 12 tables and assert EXACT zero delta!
        Map<String, Long> afterCounts = snapshotTableCounts();
        assertThat(afterCounts).isEqualTo(beforeCounts);
    }

    private UUID seedAmendmentDocument(UUID tenantId, UUID contractId, String status, Integer amendmentSeq) {
        UUID docId = UUID.randomUUID();
        UUID lifecycleChangeId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        String digest = "0".repeat(64);
        String provNum = "PROV-551-" + docId.toString().substring(0, 8);
        String amendNum = amendmentSeq == null ? null : "AMD-551-" + amendmentSeq;

        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
            jdbc.update("""
                    INSERT INTO amendment_documents (
                        id, tenant_id, contract_id, lifecycle_change_id, lifecycle_change_revision,
                        intent, initiation_trigger, provisional_number, amendment_seq, amendment_number,
                        document_kind, amendment_mode, status, current_revision_no, signature_policy,
                        action_date, contract_effective_date, currency_code,
                        tcv_delta, arr_delta, one_time_total, credit_total, content_digest,
                        evidence_class, legal_hold, is_deleted, created_by
                    ) VALUES (
                        ?, ?, ?, ?, 1,
                        'AMEND', 'API', ?, ?, ?,
                        'AMENDMENT', 'AMEND_IN_PLACE', ?, 1, 'CLICK_THROUGH',
                        DATE '2026-06-01', DATE '2026-06-01', 'USD',
                        0, 0, 0, 0, ?,
                        'STANDARD', false, false, 'it-seed'
                    )
                    """, docId, tenantId, contractId, lifecycleChangeId, provNum, amendmentSeq, amendNum, status, digest);
            String revisionStatus = "EXECUTED".equals(status) ? "EXECUTED" : "OPEN";
            jdbc.update("""
                    INSERT INTO amendment_document_revisions (
                        document_id, revision_no, tenant_id, lifecycle_change_revision,
                        target_quote_id, content_digest, inputs_snapshot_ref, status_at_close, created_by
                    ) VALUES (
                        ?, 1, ?, 1,
                        ?, ?, 'snapshot://it', ?, 'it-seed'
                    )
                    """, docId, tenantId, quoteId, digest, revisionStatus);
        });
        return docId;
    }

    private Map<String, Long> snapshotTableCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : MONITORED_TABLES) {
            Long count = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
            counts.put(table, count == null ? 0L : count);
        }
        return counts;
    }
}
