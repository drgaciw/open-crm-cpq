package com.opencrm.contract.coterm;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentApplicationUnit;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import com.opencrm.contract.domain.documents.AmendmentDocumentRevision;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.ApplicationUnitStatus;
import com.opencrm.contract.domain.documents.ApplyTargetType;
import com.opencrm.contract.domain.documents.BusinessCategory;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.DocumentKind;
import com.opencrm.contract.domain.documents.EvidenceClass;
import com.opencrm.contract.domain.documents.InitiationTrigger;
import com.opencrm.contract.domain.documents.PolicySlot;
import com.opencrm.contract.domain.documents.PriceAsOf;
import com.opencrm.contract.domain.documents.QuantitySemantics;
import com.opencrm.contract.domain.documents.RevisionCloseStatus;
import com.opencrm.contract.domain.documents.SignaturePolicy;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.documents.AmendmentApplicationUnitRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentLineRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRevisionRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wave 20 W20.1 PostgreSQL 16 integration test covering:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} against Flyway {@code V1_1..V1_36}</li>
 *   <li>DB CHECK constraints ({@code chk_amendment_documents_co_term_mode},
 *       {@code chk_amendment_documents_co_term_rate_policy}, {@code chk_amendment_line_service_period_pair},
 *       {@code chk_amendment_line_early_service_period_onetime}) rejecting invalid values with SQLSTATE 23514</li>
 *   <li>Absence of {@code merged_from_ids} column on {@code amendment_documents}</li>
 *   <li>Flyway {@code V1_36} migrate -> manual non-CASCADE rollback ({@code version='1.36'} removed) -> re-migrate</li>
 * </ul>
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
@DisplayName("Wave 20 W20.1 PostgreSQL 16 DRG-554 co-term & DRG-572 service period DB constraints and V1_36 rollback IT")
class CoTermAndOneTimeMigrationIntegrationTest {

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

    @Autowired ContractHeaderRepository contracts;
    @Autowired AmendmentDocumentRepository documents;
    @Autowired AmendmentDocumentRevisionRepository revisions;
    @Autowired AmendmentApplicationUnitRepository units;
    @Autowired AmendmentDocumentLineRepository lines;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    @DisplayName("persists V1_36 co-term & ONE_TIME retroactive service period fields, enforces 4 CHECK constraints (SQLSTATE 23514), and omits merged_from_ids")
    void v136PersistenceCheckConstraintsAndNoMergedFromIds() {
        assertThat(columnExists(jdbc, "amendment_documents", "merged_from_ids")).isFalse();

        UUID docId = UUID.randomUUID();
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-554-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("w20-it")
                        .build()));

        // Valid co-term snapshot + ONE_TIME retroactive service period persists cleanly
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            documents.saveAndFlush(AmendmentDocument.builder()
                    .id(docId)
                    .tenantId(TENANT_A)
                    .contractId(contract.getId())
                    .lifecycleChangeId(UUID.randomUUID())
                    .lifecycleChangeRevision(1)
                    .intent(AmendmentIntent.AMEND)
                    .initiationTrigger(InitiationTrigger.MANUAL)
                    .provisionalNumber("PROV-" + docId.toString().substring(0, 8))
                    .documentKind(DocumentKind.AMENDMENT)
                    .status(AmendmentDocumentStatus.DRAFT)
                    .currentRevisionNo(1)
                    .signaturePolicy(SignaturePolicy.NOT_REQUIRED)
                    .actionDate(LocalDate.of(2026, 6, 1))
                    .contractEffectiveDate(LocalDate.of(2026, 6, 1))
                    .coTermDate(LocalDate.of(2026, 12, 31))
                    .coTermMode(CoTermMode.LATEST_END)
                    .coTermAnchorDate(LocalDate.of(2026, 12, 31))
                    .coTermAnchorAgreementId(contract.getId())
                    .coTermPolicyVersion("coterm-v1")
                    .coTermRatePolicy(CoTermRatePolicy.RATES_CARRY_FORWARD)
                    .currencyCode("USD")
                    .tcvDelta(BigDecimal.ZERO)
                    .arrDelta(BigDecimal.ZERO)
                    .oneTimeTotal(new BigDecimal("500.0000"))
                    .creditTotal(BigDecimal.ZERO)
                    .contentDigest("a".repeat(64))
                    .evidenceClass(EvidenceClass.STANDARD)
                    .createdBy("w20-it")
                    .build());
            revisions.saveAndFlush(AmendmentDocumentRevision.builder()
                    .documentId(docId)
                    .revisionNo(1)
                    .tenantId(TENANT_A)
                    .lifecycleChangeRevision(1)
                    .targetQuoteId(UUID.randomUUID())
                    .contentDigest("a".repeat(64))
                    .inputsSnapshotRef("snap://w20")
                    .statusAtClose(RevisionCloseStatus.OPEN)
                    .createdBy("w20-it")
                    .build());
            units.saveAndFlush(AmendmentApplicationUnit.builder()
                    .documentId(docId)
                    .unitNo(1)
                    .tenantId(TENANT_A)
                    .dependencyOrder(1)
                    .targetType(ApplyTargetType.ONE_TIME)
                    .targetRef("one-time-1")
                    .observedCommercialRevision(0L)
                    .status(ApplicationUnitStatus.PENDING)
                    .createdBy("w20-it")
                    .build());
            lines.saveAndFlush(AmendmentDocumentLine.builder()
                    .id(UUID.randomUUID())
                    .tenantId(TENANT_A)
                    .documentId(docId)
                    .revisionNo(1)
                    .lineNo(1)
                    .changeLineRef(UUID.randomUUID())
                    .actionCode(ActionCode.ADD)
                    .businessCategory(BusinessCategory.UPSELL)
                    .applyTargetType(ApplyTargetType.ONE_TIME)
                    .quantitySemantics(QuantitySemantics.DELTA)
                    .startQty(BigDecimal.ZERO)
                    .deltaQty(BigDecimal.ONE)
                    .endQty(BigDecimal.ONE)
                    .effectiveFrom(LocalDate.of(2026, 6, 1))
                    .effectiveTo(LocalDate.of(2026, 12, 31))
                    .servicePeriodStart(LocalDate.of(2026, 4, 1))
                    .servicePeriodEnd(LocalDate.of(2026, 5, 31))
                    .chargeType(ChargeType.ONE_TIME)
                    .priceAsOf(PriceAsOf.EFFECTIVE_DATE)
                    .policySlot(PolicySlot.AMENDMENT)
                    .applicationUnitNo(1)
                    .createdBy("w20-it")
                    .build());
        });

        AmendmentDocument reloaded = documents.findById(docId).orElseThrow();
        assertThat(reloaded.getCoTermMode()).isEqualTo(CoTermMode.LATEST_END);
        assertThat(reloaded.getCoTermRatePolicy()).isEqualTo(CoTermRatePolicy.RATES_CARRY_FORWARD);

        // CHECK #1: invalid co_term_mode -> SQLSTATE 23514
        assertSqlState23514(() -> jdbc.update(
                "UPDATE amendment_documents SET co_term_mode = 'MERGE_AGREEMENTS' WHERE id = ?", docId));

        // CHECK #2: invalid co_term_rate_policy -> SQLSTATE 23514
        assertSqlState23514(() -> jdbc.update(
                "UPDATE amendment_documents SET co_term_rate_policy = 'CUSTOM_PRORATE' WHERE id = ?", docId));

        // CHECK #3: unpaired service_period_start without service_period_end -> SQLSTATE 23514
        assertSqlState23514(() -> jdbc.update(
                "UPDATE amendment_document_lines SET service_period_end = NULL WHERE document_id = ? AND line_no = 1",
                docId));

        // CHECK #4: early service_period_start on RECURRING -> SQLSTATE 23514
        assertSqlState23514(() -> jdbc.update("""
                INSERT INTO amendment_document_lines (id, tenant_id, document_id, revision_no, line_no,
                    change_line_ref, action_code, business_category, apply_target_type, quantity_semantics,
                    start_qty, delta_qty, end_qty, effective_from, effective_to, service_period_start,
                    service_period_end, charge_type, price_as_of, policy_slot, application_unit_no, created_by)
                VALUES (?, ?, ?, 1, 2, ?, 'ADD', 'UPSELL', 'ONE_TIME', 'DELTA', 0, 1, 1,
                    DATE '2026-06-01', DATE '2026-12-31', DATE '2026-04-01', DATE '2026-05-31',
                    'RECURRING', 'EFFECTIVE_DATE', 'AMENDMENT', 1, 'w20-it')
                """, UUID.randomUUID(), TENANT_A, docId, UUID.randomUUID()));
    }

    @Test
    @DisplayName("Flyway V1_36 migrates cleanly, manual non-CASCADE rollback removes version 1.36, and re-migrates cleanly")
    void flywayV136MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v136_rollback_it");
            stmt.execute("CREATE DATABASE cam_v136_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v136_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate V1_1..V1_36
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.36")
                .load()
                .migrate();

        List<String> docCols = List.of("co_term_mode", "co_term_anchor_date", "co_term_anchor_agreement_id",
                "co_term_policy_version", "co_term_rate_policy");
        List<String> lineCols = List.of("service_period_start", "service_period_end");
        for (String col : docCols) {
            assertThat(columnExists(rollbackJdbc, "amendment_documents", col)).isTrue();
        }
        for (String col : lineCols) {
            assertThat(columnExists(rollbackJdbc, "amendment_document_lines", col)).isTrue();
        }
        assertThat(historyVersionCount(rollbackJdbc, "1.36")).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "1.35")).isEqualTo(1);

        // 2. Execute manual non-CASCADE rollback
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_36__revert_coterm_and_onetime_service_period_columns.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        for (String col : docCols) {
            assertThat(columnExists(rollbackJdbc, "amendment_documents", col)).isFalse();
        }
        for (String col : lineCols) {
            assertThat(columnExists(rollbackJdbc, "amendment_document_lines", col)).isFalse();
        }
        // Existing V1_7 co_term_date MUST remain untouched
        assertThat(columnExists(rollbackJdbc, "amendment_documents", "co_term_date")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.36")).isZero();
        assertThat(historyVersionCount(rollbackJdbc, "1.35")).isEqualTo(1);

        // 3. Re-migrate V1_36 cleanly
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.36")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "1.36")).isEqualTo(1);
    }

    private static void assertSqlState23514(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("23514"));
    }

    private static String findSqlState(Throwable ex) {
        Throwable curr = ex;
        while (curr != null) {
            if (curr instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
            curr = curr.getCause();
        }
        return null;
    }

    private static boolean columnExists(JdbcTemplate jdbc, String table, String column) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema = 'contract' AND table_name = ? AND column_name = ?
                )
                """, Boolean.class, table, column);
        return Boolean.TRUE.equals(exists);
    }

    private static int historyVersionCount(JdbcTemplate jdbc, String version) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM contract.flyway_schema_history WHERE version = ?",
                Integer.class, version);
        return count == null ? 0 : count;
    }
}
