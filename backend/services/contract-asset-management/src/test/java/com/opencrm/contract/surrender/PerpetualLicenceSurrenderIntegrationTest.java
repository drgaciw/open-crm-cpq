package com.opencrm.contract.surrender;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.common.web.CorrelationIdFilter;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 23 W23.1 PostgreSQL 16 integration test covering:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} against Flyway {@code V1_1..V1_38}</li>
 *   <li>{@code schedule -> confirmRevocation} lifecycle ({@code SURRENDER_PENDING -> SURRENDERED}),
 *       wire {@code ActionCode.TERMINATE} guard, {@code notBefore} &amp; {@code replacementConfirmed} gates,
 *       and cross-tenant {@code 404}</li>
 *   <li>DB CHECK constraints rejecting premature {@code SURRENDERED} and missing {@code entitlement_end_date}
 *       on {@code amendment_document_lines} with {@code SQLSTATE 23514}</li>
 *   <li>Flyway {@code V1_38} migrate -> manual non-CASCADE rollback -> re-migrate pinned with {@code .target("1.38")}</li>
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
@DisplayName("Wave 23 W23.1 PostgreSQL 16 DRG-574 perpetual licence surrender, DB CHECK constraints, and V1_38 rollback IT")
class PerpetualLicenceSurrenderIntegrationTest {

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
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

    @Autowired WebApplicationContext context;
    @Autowired ContractHeaderRepository contracts;
    @Autowired AmendmentDocumentRepository documents;
    @Autowired AmendmentDocumentRevisionRepository revisions;
    @Autowired AmendmentApplicationUnitRepository units;
    @Autowired AmendmentDocumentLineRepository lines;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired PerpetualLicenceSurrenderService surrenderService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    @DisplayName("schedules and confirms perpetual licence surrender, enforces DB CHECK 23514 on premature SURRENDERED and missing end date, and isolates tenants")
    void scheduleConfirmChecksAndTenantIsolation() throws Exception {
        UUID docId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-574-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("w23-it")
                        .build()));

        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            documents.saveAndFlush(AmendmentDocument.builder()
                    .id(docId)
                    .tenantId(TENANT_A)
                    .contractId(contract.getId())
                    .lifecycleChangeId(UUID.randomUUID())
                    .lifecycleChangeRevision(1)
                    .intent(AmendmentIntent.RESTRUCTURE)
                    .initiationTrigger(InitiationTrigger.MANUAL)
                    .provisionalNumber("PROV-" + docId.toString().substring(0, 8))
                    .documentKind(DocumentKind.AMENDMENT)
                    .status(AmendmentDocumentStatus.EXECUTED)
                    .currentRevisionNo(1)
                    .executedRevisionNo(1)
                    .signaturePolicy(SignaturePolicy.NOT_REQUIRED)
                    .actionDate(LocalDate.of(2026, 6, 1))
                    .contractEffectiveDate(LocalDate.of(2026, 6, 1))
                    .currencyCode("USD")
                    .tcvDelta(BigDecimal.ZERO)
                    .arrDelta(BigDecimal.ZERO)
                    .oneTimeTotal(BigDecimal.ZERO)
                    .creditTotal(BigDecimal.ZERO)
                    .contentDigest("b".repeat(64))
                    .evidenceClass(EvidenceClass.STANDARD)
                    .createdBy("w23-it")
                    .build());
            revisions.saveAndFlush(AmendmentDocumentRevision.builder()
                    .documentId(docId)
                    .revisionNo(1)
                    .tenantId(TENANT_A)
                    .lifecycleChangeRevision(1)
                    .targetQuoteId(UUID.randomUUID())
                    .contentDigest("b".repeat(64))
                    .inputsSnapshotRef("snap://w23")
                    .statusAtClose(RevisionCloseStatus.OPEN)
                    .createdBy("w23-it")
                    .build());
            units.saveAndFlush(AmendmentApplicationUnit.builder()
                    .documentId(docId)
                    .unitNo(1)
                    .tenantId(TENANT_A)
                    .dependencyOrder(1)
                    .targetType(ApplyTargetType.ENTITLEMENT)
                    .targetRef("perp-1")
                    .observedCommercialRevision(0L)
                    .status(ApplicationUnitStatus.PENDING)
                    .createdBy("w23-it")
                    .build());
            lines.saveAndFlush(AmendmentDocumentLine.builder()
                    .id(lineId)
                    .tenantId(TENANT_A)
                    .documentId(docId)
                    .revisionNo(1)
                    .lineNo(1)
                    .changeLineRef(UUID.randomUUID())
                    .actionCode(ActionCode.TERMINATE)
                    .businessCategory(BusinessCategory.CANCELLATION)
                    .applyTargetType(ApplyTargetType.ENTITLEMENT)
                    .quantitySemantics(QuantitySemantics.ABSOLUTE)
                    .startQty(BigDecimal.TEN)
                    .deltaQty(BigDecimal.TEN.negate())
                    .endQty(BigDecimal.ZERO)
                    .effectiveFrom(LocalDate.of(2026, 6, 1))
                    .effectiveTo(LocalDate.of(2026, 6, 30))
                    .chargeType(ChargeType.ONE_TIME)
                    .priceAsOf(PriceAsOf.EFFECTIVE_DATE)
                    .policySlot(PolicySlot.AMENDMENT)
                    .applicationUnitNo(1)
                    .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                    .entitlementEndDate(LocalDate.of(2026, 6, 30))
                    .convertedFromLineIds("PERP-LINE-1")
                    .createdBy("w23-it")
                    .build());
        });

        // DB CHECK on amendment_document_lines: PERPETUAL_SURRENDER without entitlement_end_date -> SQLSTATE 23514
        assertSqlState23514(() -> jdbc.update(
                "UPDATE amendment_document_lines SET entitlement_end_date = NULL WHERE id = ?", lineId));

        String repA = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String repB = TestTokens.user("rep-b", "CPQ.User").tenant(TENANT_B.toString()).bearer();
        String base = PerpetualLicenceSurrenderController.BASE_PATH;

        // 1. Schedule surrender -> 201 SURRENDER_PENDING / SCHEDULED
        MvcResult schedRes = mvc.perform(post(base + "/schedule")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "documentId": "%s",
                                  "sourceLineId": "%s",
                                  "actionCode": "TERMINATE",
                                  "terminationDisposition": "PERPETUAL_SURRENDER",
                                  "entitlementEndDate": "2026-06-30",
                                  "convertedFromLineIds": ["PERP-LINE-1"]
                                }
                                """.formatted(contract.getId(), docId, lineId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.actionCode").value("TERMINATE"))
                .andExpect(jsonPath("$.data.commitmentStatus").value("SURRENDER_PENDING"))
                .andExpect(jsonPath("$.data.revokeStatus").value("SCHEDULED"))
                .andExpect(jsonPath("$.data.notBefore").value("2026-06-30"))
                .andExpect(jsonPath("$.data.commercialRightsEndDate").value("2026-06-30"))
                .andReturn();
        UUID surrenderId = UUID.fromString(JsonPath.read(schedRes.getResponse().getContentAsString(), "$.data.id"));

        // 2. DB CHECK on perpetual_licence_surrenders: premature SURRENDERED without evidence/confirmation -> SQLSTATE 23514
        assertSqlState23514(() -> jdbc.update(
                "UPDATE perpetual_licence_surrenders SET commitment_status = 'SURRENDERED' WHERE id = ?",
                surrenderId));

        // 3. Cross-tenant GET -> 404
        mvc.perform(get(base + "/" + surrenderId).header(HttpHeaders.AUTHORIZATION, repB))
                .andExpect(status().isNotFound());

        // 4. Confirm before notBefore -> 409 REVOCATION_BEFORE_NOT_BEFORE
        mvc.perform(post(base + "/" + surrenderId + "/confirm-revocation")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"replacementConfirmed":true,"revocationEvidenceRef":"EV-574-1","effectiveAt":"2026-06-29"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(PerpetualLicenceSurrenderService.REVOCATION_BEFORE_NOT_BEFORE));

        // 5. Confirm with replacementConfirmed=true & effectiveAt >= notBefore -> 200 SURRENDERED / CONFIRMED
        mvc.perform(post(base + "/" + surrenderId + "/confirm-revocation")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"replacementConfirmed":true,"revocationEvidenceRef":"EV-574-1","effectiveAt":"2026-06-30"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.commitmentStatus").value("SURRENDERED"))
                .andExpect(jsonPath("$.data.revokeStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.replacementConfirmed").value(true))
                .andExpect(jsonPath("$.data.revocationEvidenceRef").value("EV-574-1"));
    }

    @Test
    @DisplayName("Flyway V1_38 migrates cleanly (.target=1.38), manual non-CASCADE rollback removes version 1.38, and re-migrates cleanly")
    void flywayV138MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v138_rollback_it");
            stmt.execute("CREATE DATABASE cam_v138_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v138_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate V1_1..V1_38 (pinned with .target("1.38"))
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.38")
                .load()
                .migrate();

        assertThat(tableExists(rollbackJdbc, "perpetual_licence_surrenders")).isTrue();
        assertThat(columnExists(rollbackJdbc, "amendment_document_lines", "termination_disposition")).isTrue();
        assertThat(columnExists(rollbackJdbc, "amendment_document_lines", "entitlement_end_date")).isTrue();
        assertThat(columnExists(rollbackJdbc, "amendment_document_lines", "converted_from_line_ids")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.38")).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "1.37")).isEqualTo(1);

        // 2. Execute manual non-CASCADE rollback
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_38__revert_perpetual_licence_surrender.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(tableExists(rollbackJdbc, "perpetual_licence_surrenders")).isFalse();
        assertThat(columnExists(rollbackJdbc, "amendment_document_lines", "termination_disposition")).isFalse();
        assertThat(columnExists(rollbackJdbc, "amendment_document_lines", "entitlement_end_date")).isFalse();
        assertThat(columnExists(rollbackJdbc, "amendment_document_lines", "converted_from_line_ids")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "1.38")).isZero();
        assertThat(historyVersionCount(rollbackJdbc, "1.37")).isEqualTo(1);

        // 3. Re-migrate V1_38 cleanly (pinned with .target("1.38"))
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.38")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(tableExists(rollbackJdbc, "perpetual_licence_surrenders")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.38")).isEqualTo(1);
    }

    @Test
    @DisplayName("DRG-1016/1017: concurrent scheduleSurrender recovers cleanly in REQUIRES_NEW tx without aborted-tx 500, and future notBefore rejects forged future effectiveAt")
    void concurrentScheduleRecoveryAndPrematureRevocationGuardOnPostgres() throws Exception {
        UUID docId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        LocalDate futureEndDate = LocalDate.now(ZoneOffset.UTC).plusDays(30);

        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-574-CONC-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(futureEndDate.plusDays(60))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(1)
                        .createdBy("w28-it")
                        .build()));

        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            documents.saveAndFlush(AmendmentDocument.builder()
                    .id(docId)
                    .tenantId(TENANT_A)
                    .contractId(contract.getId())
                    .lifecycleChangeId(UUID.randomUUID())
                    .lifecycleChangeRevision(1)
                    .intent(AmendmentIntent.RESTRUCTURE)
                    .initiationTrigger(InitiationTrigger.MANUAL)
                    .provisionalNumber("PROV-CONC-" + docId.toString().substring(0, 8))
                    .documentKind(DocumentKind.AMENDMENT)
                    .status(AmendmentDocumentStatus.EXECUTED)
                    .currentRevisionNo(1)
                    .executedRevisionNo(1)
                    .signaturePolicy(SignaturePolicy.NOT_REQUIRED)
                    .actionDate(LocalDate.now(ZoneOffset.UTC))
                    .contractEffectiveDate(LocalDate.now(ZoneOffset.UTC))
                    .currencyCode("USD")
                    .tcvDelta(BigDecimal.ZERO)
                    .arrDelta(BigDecimal.ZERO)
                    .oneTimeTotal(BigDecimal.ZERO)
                    .creditTotal(BigDecimal.ZERO)
                    .contentDigest("c".repeat(64))
                    .evidenceClass(EvidenceClass.STANDARD)
                    .createdBy("w28-it")
                    .build());
            revisions.saveAndFlush(AmendmentDocumentRevision.builder()
                    .documentId(docId)
                    .revisionNo(1)
                    .tenantId(TENANT_A)
                    .lifecycleChangeRevision(1)
                    .targetQuoteId(UUID.randomUUID())
                    .contentDigest("c".repeat(64))
                    .inputsSnapshotRef("snap://w28-conc")
                    .statusAtClose(RevisionCloseStatus.EXECUTED)
                    .createdBy("w28-it")
                    .build());
            units.saveAndFlush(AmendmentApplicationUnit.builder()
                    .documentId(docId)
                    .unitNo(1)
                    .tenantId(TENANT_A)
                    .dependencyOrder(1)
                    .targetType(ApplyTargetType.ENTITLEMENT)
                    .targetRef("perp-conc-1")
                    .observedCommercialRevision(0L)
                    .status(ApplicationUnitStatus.PENDING)
                    .createdBy("w28-it")
                    .build());
            lines.saveAndFlush(AmendmentDocumentLine.builder()
                    .id(lineId)
                    .tenantId(TENANT_A)
                    .documentId(docId)
                    .revisionNo(1)
                    .lineNo(1)
                    .changeLineRef(UUID.randomUUID())
                    .actionCode(ActionCode.TERMINATE)
                    .businessCategory(BusinessCategory.CANCELLATION)
                    .applyTargetType(ApplyTargetType.ENTITLEMENT)
                    .quantitySemantics(QuantitySemantics.ABSOLUTE)
                    .startQty(BigDecimal.TEN)
                    .deltaQty(BigDecimal.TEN.negate())
                    .endQty(BigDecimal.ZERO)
                    .effectiveFrom(LocalDate.now(ZoneOffset.UTC))
                    .effectiveTo(futureEndDate)
                    .chargeType(ChargeType.ONE_TIME)
                    .priceAsOf(PriceAsOf.EFFECTIVE_DATE)
                    .policySlot(PolicySlot.AMENDMENT)
                    .applicationUnitNo(1)
                    .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                    .entitlementEndDate(futureEndDate)
                    .convertedFromLineIds("PERP-CONC-1")
                    .createdBy("w28-it")
                    .build());
        });

        // 1. Launch 6 concurrent threads scheduling the EXACT same (tenantId, documentId, sourceLineId)
        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        LicenceSurrenderDtos.ScheduleSurrenderRequest req = new LicenceSurrenderDtos.ScheduleSurrenderRequest(
                contract.getId(), docId, lineId, "TERMINATE", TerminationDisposition.PERPETUAL_SURRENDER,
                futureEndDate, List.of("PERP-CONC-1"));

        var executor = Executors.newFixedThreadPool(threads);
        List<LicenceSurrenderDtos.PerpetualLicenceSurrenderDto> results = new ArrayList<>();
        try {
            List<Future<LicenceSurrenderDtos.PerpetualLicenceSurrenderDto>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final String actor = "rep-conc-" + i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return surrenderService.scheduleSurrender(TENANT_A, actor, req);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<LicenceSurrenderDtos.PerpetualLicenceSurrenderDto> f : futures) {
                results.add(f.get(15, TimeUnit.SECONDS));
            }
        } finally {
            executor.shutdownNow();
        }

        // All 6 threads succeeded with the exact same surrender ID; exactly 1 fresh insert + 5 idempotent replays; 1 DB row
        UUID winningId = results.getFirst().id();
        assertThat(results).allSatisfy(r -> assertThat(r.id()).isEqualTo(winningId));
        assertThat(results.stream().filter(r -> !r.idempotentReplay()).count()).isEqualTo(1L);
        assertThat(results.stream().filter(perpetualLicenceSurrender -> perpetualLicenceSurrender.idempotentReplay()).count())
                .isEqualTo(threads - 1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM perpetual_licence_surrenders WHERE document_id = ? AND source_line_id = ?",
                Integer.class, docId, lineId)).isEqualTo(1);

        // 2. Conflicting convertedFromLineIds replay -> 409 IDEMPOTENCY_CONFLICT
        LicenceSurrenderDtos.ScheduleSurrenderRequest conflicting = new LicenceSurrenderDtos.ScheduleSurrenderRequest(
                contract.getId(), docId, lineId, "TERMINATE", TerminationDisposition.PERPETUAL_SURRENDER,
                futureEndDate, List.of("PERP-DIFFERENT"));
        assertThatThrownBy(() -> surrenderService.scheduleSurrender(TENANT_A, "rep-conflict", conflicting))
                .isInstanceOf(com.opencrm.common.exception.BusinessException.class)
                .satisfies(ex -> assertThat(((com.opencrm.common.exception.BusinessException) ex).getErrorCode())
                        .isEqualTo(PerpetualLicenceSurrenderService.IDEMPOTENCY_CONFLICT));

        // 3. Premature confirmation before future notBefore MUST be rejected 409 even when caller passes future effectiveAt!
        String repA = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        mvc.perform(post(PerpetualLicenceSurrenderController.BASE_PATH + "/" + winningId + "/confirm-revocation")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"replacementConfirmed":true,"revocationEvidenceRef":"EV-FORGED-FUTURE","effectiveAt":"%s"}
                                """.formatted(futureEndDate.plusDays(1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(PerpetualLicenceSurrenderService.REVOCATION_BEFORE_NOT_BEFORE));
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

    private static boolean tableExists(JdbcTemplate jdbc, String table) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'contract' AND table_name = ?
                )
                """, Boolean.class, table);
        return Boolean.TRUE.equals(exists);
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
