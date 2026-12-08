package com.opencrm.contract.usage.provenance;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.MeterReadingDisputeDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.TrueUpMeterSnapshotDto;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.UsageReadingProvenanceDto;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-570 {@link MeterProvenanceController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = MeterProvenanceAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class MeterProvenanceAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID READING_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID SNAPSHOT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final MeterProvenanceAndSnapshotService SERVICE = mock(MeterProvenanceAndSnapshotService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            MeterProvenanceSecurityConfiguration.class,
            MeterProvenanceController.class
    })
    static class App {
        @Bean
        MeterProvenanceAndSnapshotService meterProvenanceAndSnapshotService() {
            return SERVICE;
        }
    }

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(SERVICE);
        when(SERVICE.getReading(any(), any())).thenReturn(new UsageReadingProvenanceDto(
                READING_ID, "SUB-1", null, "CORES", BigDecimal.TEN, "CORE",
                Instant.now().minusSeconds(60), Instant.now(), "a".repeat(64),
                MeterReadingStatus.PROVISIONAL, MeterSourceKind.INTERNAL_TELEMETRY,
                null, null, null, null));
        when(SERVICE.attestReading(any(), any(), any(), any())).thenReturn(new UsageReadingProvenanceDto(
                READING_ID, "SUB-1", null, "CORES", BigDecimal.TEN, "CORE",
                Instant.now().minusSeconds(60), Instant.now(), "a".repeat(64),
                MeterReadingStatus.ATTESTED, MeterSourceKind.INTERNAL_TELEMETRY,
                "ada", Instant.now(), "MANUAL_AUDIT", null));
        when(SERVICE.freezeSnapshot(any(), any(), any())).thenReturn(new TrueUpMeterSnapshotDto(
                SNAPSHOT_ID, UUID.randomUUID(), "SUB-1", "CORES",
                Instant.now().minusSeconds(60), Instant.now(),
                TrueUpSnapshotStatus.FROZEN, "b".repeat(64), Instant.now(), "ada", "v1", List.of()));
        when(SERVICE.openDispute(any(), any(), any())).thenReturn(new MeterReadingDisputeDto(
                UUID.randomUUID(), READING_ID, null, false, MeterDisputeStatus.OPEN,
                false, false, false, "Disputed", "sales", Instant.now()));
    }

    @Test
    void anonymousIs401AndNonAdminAttestOrFreezeIs403() throws Exception {
        String base = "/api/v1/contracts/usage-provenance";

        mvc.perform(get(base + "/readings/" + READING_ID)).andExpect(status().isUnauthorized());
        mvc.perform(post(base + "/readings/" + READING_ID + "/attest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"attestationMethod\":\"AUDIT\"}"))
                .andExpect(status().isUnauthorized());

        String cpq = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String roleless = TestTokens.user("nobody").tenant(TENANT_A.toString()).bearer();

        mvc.perform(post(base + "/readings/" + READING_ID + "/attest")
                        .header(HttpHeaders.AUTHORIZATION, cpq)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"attestationMethod\":\"AUDIT\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/snapshots/" + SNAPSHOT_ID + "/freeze")
                        .header(HttpHeaders.AUTHORIZATION, cpq))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/disputes")
                        .header(HttpHeaders.AUTHORIZATION, roleless)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"usageRecordId\":\"" + READING_ID + "\",\"reason\":\"Check\"}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(SERVICE);
    }

    @Test
    void commercialCanReadAndOpenDisputeWhileAdminCanAttestAndFreeze() throws Exception {
        String base = "/api/v1/contracts/usage-provenance";
        String cpq = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String admin = TestTokens.user("ada", "Admin").tenant(TENANT_A.toString()).bearer();

        mvc.perform(get(base + "/readings/" + READING_ID).header(HttpHeaders.AUTHORIZATION, cpq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.readingStatus").value("PROVISIONAL"));
        mvc.perform(post(base + "/disputes")
                        .header(HttpHeaders.AUTHORIZATION, cpq)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"usageRecordId\":\"" + READING_ID + "\",\"reason\":\"Overcount\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        mvc.perform(post(base + "/readings/" + READING_ID + "/attest")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"attestationMethod\":\"MANUAL_AUDIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.readingStatus").value("ATTESTED"));
        mvc.perform(post(base + "/snapshots/" + SNAPSHOT_ID + "/freeze")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FROZEN"));
    }
}
