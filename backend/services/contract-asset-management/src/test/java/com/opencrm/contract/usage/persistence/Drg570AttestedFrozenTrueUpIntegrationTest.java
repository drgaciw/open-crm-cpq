package com.opencrm.contract.usage.persistence;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.usage.ingestion.UsageIngestionController;
import com.opencrm.contract.usage.provenance.MeterProvenanceController;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
@DisplayName("DRG-570 PostgreSQL true-up from attested frozen snapshots")
class Drg570AttestedFrozenTrueUpIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    private MockMvc mvc;
    private String admin;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = TestTokens.user("admin-570", "Admin").tenant(TENANT.toString()).bearer();
    }

    @Test
    @DisplayName("unfrozen snapshot is rejected; frozen attested 113 excess-only pins id+hash; post-freeze dispute keeps original hash")
    void frozenSnapshotTrueUpPinsEvidenceAndRejectsUnfrozen() throws Exception {
        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"metricCode":"CORE","metricCategory":"CORE","displayName":"Cores",
                                 "unitOfMeasure":"cores","lateArrivalGraceHours":24}
                                """))
                .andExpect(status().isCreated());

        MvcResult ingested = mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"drg570-113","subscriptionId":"SUB-570","contractId":"%s",
                                 "metricCode":"CORE","quantity":113,"windowStart":"2026-11-01T00:00:00Z",
                                 "windowEnd":"2026-12-01T00:00:00Z","sourceSystem":"collector"}
                                """.formatted(CONTRACT)))
                .andExpect(status().isCreated())
                .andReturn();
        String readingId = JsonPath.read(ingested.getResponse().getContentAsString(), "$.data.id");

        MvcResult openSnap = mvc.perform(post(MeterProvenanceController.BASE_PATH + "/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractId":"%s","subscriptionId":"SUB-570","metricCode":"CORE",
                                 "windowStart":"2026-11-01T00:00:00Z","windowEnd":"2026-12-01T00:00:00Z",
                                 "policyVersion":"1","usageRecordIds":["%s"]}
                                """.formatted(CONTRACT, readingId)))
                .andExpect(status().isCreated())
                .andReturn();
        String snapshotId = JsonPath.read(openSnap.getResponse().getContentAsString(), "$.data.id");

        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trueUpBody(snapshotId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(TrueUpSnapshotEvidenceLoader.SNAPSHOT_NOT_FROZEN));

        mvc.perform(post(MeterProvenanceController.BASE_PATH + "/readings/" + readingId + "/attest")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attestationMethod\":\"MANUAL_AUDIT_SIGN_OFF\"}"))
                .andExpect(status().isOk());

        MvcResult frozen = mvc.perform(post(MeterProvenanceController.BASE_PATH + "/snapshots/" + snapshotId + "/freeze")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andReturn();
        String hash = JsonPath.read(frozen.getResponse().getContentAsString(), "$.data.contentHash");

        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trueUpBody(snapshotId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.trueUpAmount").value(320.0))
                .andExpect(jsonPath("$.data.snapshotId").value(snapshotId))
                .andExpect(jsonPath("$.data.snapshotContentHash").value(hash));

        mvc.perform(post(MeterProvenanceController.BASE_PATH + "/disputes")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"usageRecordId":"%s","snapshotId":"%s","reason":"post-freeze overcount"}
                                """.formatted(readingId, snapshotId)))
                .andExpect(status().isCreated());

        String persistedHash = jdbc.queryForObject(
                "SELECT content_hash FROM trueup_meter_snapshots WHERE id = ?", String.class, UUID.fromString(snapshotId));
        assertThat(persistedHash).isEqualTo(hash);
        List<String> pinned = jdbc.query(
                "SELECT pinned_status FROM trueup_meter_snapshot_readings WHERE snapshot_id = ?",
                (rs, row) -> rs.getString(1), UUID.fromString(snapshotId));
        assertThat(pinned).containsExactly("ATTESTED");
    }

    private static String trueUpBody(String snapshotId) {
        return """
                {"subscriptionId":"SUB-570","contractId":"%s","metricCode":"CORE","currencyCode":"USD",
                 "contractedEntitlement":100,"assessmentDate":"2026-12-01","snapshotId":"%s","excessOnly":false,
                 "candidatePolicies":[{"policyId":"33333333-3333-4333-8333-333333333333","policyVersion":1,
                 "scope":"AGREEMENT","aggregation":"PEAK","measurementWindowMonths":9,"tolerancePct":5,
                 "packSize":8,"overageUnitRate":40.00,"backdatingRule":"NONE","trueDownRule":"NEVER"}]}
                """.formatted(CONTRACT, snapshotId);
    }
}
