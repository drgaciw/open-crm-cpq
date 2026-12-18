package com.opencrm.contract.maintenance;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.TermModel;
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
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 14 DRG-556 end-to-end PostgreSQL 16 integration suite verifying:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} against Flyway {@code V1_1..V1_33}</li>
 *   <li>End-to-end persistence of PERPETUAL, linked MAINTENANCE, and TERM_LICENSE lines and RN5 renewal eligibility</li>
 *   <li>PostgreSQL CHECK constraints ({@code chk_contract_lines_is_permanent}, {@code chk_contract_lines_maintenance_link})
 *       and trigger ({@code trg_contract_lines_validate_perpetual_link}) rejecting cross-contract and quantity mismatches</li>
 *   <li>Flyway {@code V1_33} migrate -> manual non-CASCADE rollback -> re-migrate on an isolated DB</li>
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
@DisplayName("Wave 14 DRG-556 PostgreSQL 16 perpetual/maintenance linkage, DB constraints, RN5 guard, and V1_33 rollback IT")
class PerpetualMaintenanceIntegrationTest {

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
    @DisplayName("end-to-end API registration, RN5 eligibility, cross-tenant 404, and PostgreSQL CHECK/trigger enforcement")
    void endToEndLinkageRn5AndDatabaseConstraints() throws Exception {
        ContractHeader contractA = seedContract(TENANT_A, "C-556-A-" + UUID.randomUUID().toString().substring(0, 6));
        ContractHeader contractB = seedContract(TENANT_A, "C-556-B-" + UUID.randomUUID().toString().substring(0, 6));

        String adminA = TestTokens.user("admin-a", "Admin").tenant(TENANT_A.toString()).bearer();
        String repA = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String repB = TestTokens.user("rep-b", "CPQ.User").tenant(TENANT_B.toString()).bearer();
        String pathA = "/api/v1/contracts/" + contractA.getId() + "/license-lines";

        // 1. Register PERPETUAL line (64 cores)
        MvcResult perpRes = mvc.perform(post(pathA)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "lineNo": 1,
                                  "acceptedLineUuid": "acc-perp-%s",
                                  "productExternalId": "ONPREM-CORE-PERP",
                                  "productName": "Core Perpetual Licence",
                                  "quantity": 64.0000,
                                  "effectiveFrom": "2026-01-01",
                                  "chargeType": "ONE_TIME",
                                  "licenseModel": "PERPETUAL"
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.licenseModel").value("PERPETUAL"))
                .andExpect(jsonPath("$.data.isPermanent").value(true))
                .andReturn();
        String perpId = JsonPath.read(perpRes.getResponse().getContentAsString(), "$.data.id");

        // 2. Register linked MAINTENANCE line (exact 64 cores)
        MvcResult maintRes = mvc.perform(post(pathA)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "lineNo": 2,
                                  "acceptedLineUuid": "acc-maint-%s",
                                  "productExternalId": "ONPREM-SUPPORT-STD",
                                  "productName": "Annual Maintenance",
                                  "quantity": 64.0000,
                                  "effectiveFrom": "2026-01-01",
                                  "effectiveTo": "2026-12-31",
                                  "chargeType": "RECURRING",
                                  "licenseModel": "MAINTENANCE",
                                  "relatedPerpetualLineId": "%s"
                                }
                                """.formatted(UUID.randomUUID(), perpId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.licenseModel").value("MAINTENANCE"))
                .andExpect(jsonPath("$.data.isPermanent").value(false))
                .andExpect(jsonPath("$.data.relatedPerpetualLineId").value(perpId))
                .andReturn();
        String maintId = JsonPath.read(maintRes.getResponse().getContentAsString(), "$.data.id");

        // 3. Register standalone TERM_LICENSE line (no perpetual parent)
        MvcResult termRes = mvc.perform(post(pathA)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "lineNo": 3,
                                  "acceptedLineUuid": "acc-term-%s",
                                  "productExternalId": "ONPREM-TERM-3Y",
                                  "quantity": 32.0000,
                                  "effectiveFrom": "2026-01-01",
                                  "effectiveTo": "2026-12-31",
                                  "chargeType": "RECURRING",
                                  "licenseModel": "TERM_LICENSE"
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.licenseModel").value("TERM_LICENSE"))
                .andExpect(jsonPath("$.data.isPermanent").value(false))
                .andReturn();
        String termId = JsonPath.read(termRes.getResponse().getContentAsString(), "$.data.id");

        // 4. Commercial GET list returns all 3 lines; Tenant B gets 404
        mvc.perform(get(pathA).header(HttpHeaders.AUTHORIZATION, repA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3));
        mvc.perform(get(pathA).header(HttpHeaders.AUTHORIZATION, repB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value(PerpetualMaintenanceLinkageService.CONTRACT_NOT_FOUND));

        // 5. RN5 renewal eligibility checks
        mvc.perform(post(pathA + "/renewal-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractLineId":"%s","action":"RENEW"}
                                """.formatted(perpId)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(PerpetualMaintenanceLinkageService.PERPETUAL_LINE_NOT_RENEWABLE));

        mvc.perform(post(pathA + "/renewal-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractLineId":"%s","action":"REMOVE"}
                                """.formatted(perpId)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(PerpetualMaintenanceLinkageService.PERPETUAL_LINE_NOT_RENEWABLE));

        mvc.perform(post(pathA + "/renewal-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractLineId":"%s","action":"NO_CHANGE"}
                                """.formatted(perpId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.linkedActiveMaintenanceLineIds[0]").value(maintId));

        mvc.perform(post(pathA + "/renewal-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractLineId":"%s","action":"RENEW"}
                                """.formatted(maintId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.relatedPerpetualLineId").value(perpId))
                .andExpect(jsonPath("$.data.licenceRenewed").value(false));

        mvc.perform(post(pathA + "/renewal-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractLineId":"%s","action":"RENEW"}
                                """.formatted(termId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.licenceRenewed").value(true));

        mvc.perform(post(pathA + "/renewal-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractLineId":"%s","action":"VERSION_DATE_REFRESH"}
                                """.formatted(perpId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(false))
                .andExpect(jsonPath("$.data.refusalCode").value(PerpetualMaintenanceLinkageService.VERSION_DATE_NOT_COMMERCIAL_RENEWAL));

        // 6. Direct PostgreSQL V1_33 CHECK constraints and trigger enforcement (SQLSTATE 23514)
        UUID perpUuid = UUID.fromString(perpId);

        // 6a. chk_contract_lines_is_permanent rejects PERPETUAL with is_permanent = false
        assertSqlState23514(() -> jdbc.update("""
                INSERT INTO contract_lines (id, tenant_id, contract_id, line_no, accepted_line_uuid,
                    product_external_id, quantity, status, effective_from, charge_type,
                    license_model, is_permanent, related_perpetual_line_id, created_by)
                VALUES (?, ?, ?, 90, ?, 'SKU-BAD', 10, 'ACTIVE', DATE '2026-01-01', 'ONE_TIME',
                    'PERPETUAL', false, NULL, 'db-check')
                """, UUID.randomUUID(), TENANT_A, contractA.getId(), "acc-bad-perm-" + UUID.randomUUID()));

        // 6b. chk_contract_lines_maintenance_link rejects MAINTENANCE with null related_perpetual_line_id
        assertSqlState23514(() -> jdbc.update("""
                INSERT INTO contract_lines (id, tenant_id, contract_id, line_no, accepted_line_uuid,
                    product_external_id, quantity, status, effective_from, charge_type,
                    license_model, is_permanent, related_perpetual_line_id, created_by)
                VALUES (?, ?, ?, 91, ?, 'SKU-BAD', 64, 'ACTIVE', DATE '2026-01-01', 'RECURRING',
                    'MAINTENANCE', false, NULL, 'db-check')
                """, UUID.randomUUID(), TENANT_A, contractA.getId(), "acc-bad-link-" + UUID.randomUUID()));

        // 6c. Trigger rejects cross-contract maintenance link (contractB pointing to contractA's perpetual line)
        assertSqlState23514(() -> jdbc.update("""
                INSERT INTO contract_lines (id, tenant_id, contract_id, line_no, accepted_line_uuid,
                    product_external_id, quantity, status, effective_from, charge_type,
                    license_model, is_permanent, related_perpetual_line_id, created_by)
                VALUES (?, ?, ?, 1, ?, 'SKU-CROSS', 64, 'ACTIVE', DATE '2026-01-01', 'RECURRING',
                    'MAINTENANCE', false, ?, 'db-check')
                """, UUID.randomUUID(), TENANT_A, contractB.getId(), "acc-cross-" + UUID.randomUUID(), perpUuid));

        // 6d. Trigger rejects maintenance quantity mismatch (32 vs 64)
        assertSqlState23514(() -> jdbc.update("""
                INSERT INTO contract_lines (id, tenant_id, contract_id, line_no, accepted_line_uuid,
                    product_external_id, quantity, status, effective_from, charge_type,
                    license_model, is_permanent, related_perpetual_line_id, created_by)
                VALUES (?, ?, ?, 92, ?, 'SKU-QTY', 32, 'ACTIVE', DATE '2026-01-01', 'RECURRING',
                    'MAINTENANCE', false, ?, 'db-check')
                """, UUID.randomUUID(), TENANT_A, contractA.getId(), "acc-qty-" + UUID.randomUUID(), perpUuid));
    }

    @Test
    @DisplayName("Flyway V1_33 migrates cleanly, manual non-CASCADE rollback drops trigger/function/index/constraints/columns & version 1.33, and re-migrates cleanly")
    void flywayV133MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v133_rollback_it");
            stmt.execute("CREATE DATABASE cam_v133_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v133_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate V1_1..V1_33
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.33")
                .load()
                .migrate();

        List<String> v133Columns = List.of("license_model", "is_permanent", "related_perpetual_line_id");
        for (String col : v133Columns) {
            assertThat(columnExists(rollbackJdbc, "contract_lines", col)).as("column " + col).isTrue();
        }
        assertThat(historyVersionCount(rollbackJdbc, "1.33")).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "1.32")).isEqualTo(1);

        // 2. Execute manual V1_33 rollback (verify ZERO CASCADE in executable SQL)
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_33__revert_perpetual_maintenance_linkage.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        for (String col : v133Columns) {
            assertThat(columnExists(rollbackJdbc, "contract_lines", col)).as("dropped " + col).isFalse();
        }
        assertThat(historyVersionCount(rollbackJdbc, "1.33")).isZero();
        assertThat(historyVersionCount(rollbackJdbc, "1.32")).isEqualTo(1);

        // 3. Re-migrate V1_33 cleanly
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.33")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        for (String col : v133Columns) {
            assertThat(columnExists(rollbackJdbc, "contract_lines", col)).as("restored " + col).isTrue();
        }
        assertThat(historyVersionCount(rollbackJdbc, "1.33")).isEqualTo(1);
    }

    private ContractHeader seedContract(UUID tenantId, String number) {
        return new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(ContractHeader.builder()
                .tenantId(tenantId)
                .contractNumber(number)
                .customerAccountId(UUID.randomUUID())
                .termModel(TermModel.TERMED)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .status(ContractStatus.ACTIVE)
                .lastExecutedSeq(0)
                .createdBy("it-seed")
                .build()));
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
