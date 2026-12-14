package com.opencrm.contract.usage.ingestion;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-557 / DRG-470 RBAC, JWT {@code tid} UUID enforcement, and cross-tenant isolation security tests
 * running the real ADR-016 security chain in {@code jwt} mode with real RS256 signed tokens.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = UsageIngestionSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-557/470 usage ingestion API: Admin-only RBAC, JWT tid UUID required, cross-tenant isolation")
class UsageIngestionSecurityTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String TENANT_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

    private static final String METER_BODY = """
            {
              "tenantId": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
              "metricCode": "API_CALLS",
              "metricCategory": "API_CALL",
              "displayName": "API Calls",
              "unitOfMeasure": "CALL",
              "lateArrivalGraceHours": 24
            }
            """;

    private static final String USAGE_BODY = """
            {
              "tenantId": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
              "idempotencyKey": "sec-idem-1",
              "subscriptionId": "SUB-SEC-1",
              "contractId": "CTR-SEC-1",
              "metricCode": "API_CALLS",
              "quantity": 120.5,
              "windowStart": "2026-06-15T00:00:00Z",
              "windowEnd": "2026-06-15T01:00:00Z",
              "sourceSystem": "telemetry-agent"
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            UsageIngestionSecurityConfiguration.class,
            UsageIngestionConfiguration.class,
            UsageIngestionController.class,
            UsageIngestionService.class,
            GlobalExceptionHandler.class
    })
    static class App {
        static final Map<String, MeterDefinition> METERS = new ConcurrentHashMap<>();
        static final Map<String, UsageRecord> RECORDS = new ConcurrentHashMap<>();

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-06-15T02:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        MeterDefinitionRepository meterDefinitionRepository() {
            MeterDefinitionRepository repo = mock(MeterDefinitionRepository.class);
            when(repo.saveAndFlush(any(MeterDefinition.class))).thenAnswer(inv -> {
                MeterDefinition m = inv.getArgument(0);
                METERS.put(m.getTenantId() + "|" + m.getMetricCode(), m);
                return m;
            });
            when(repo.findByTenantIdAndMetricCode(any(UUID.class), anyString())).thenAnswer(inv -> {
                UUID t = inv.getArgument(0);
                String code = inv.getArgument(1);
                return Optional.ofNullable(METERS.get(t + "|" + code));
            });
            when(repo.findByTenantIdOrderByMetricCodeAsc(any(UUID.class))).thenAnswer(inv -> {
                UUID t = inv.getArgument(0);
                return METERS.values().stream()
                        .filter(m -> t.equals(m.getTenantId()))
                        .sorted(Comparator.comparing((MeterDefinition meterDefinition) -> meterDefinition.getMetricCode()))
                        .toList();
            });
            return repo;
        }

        @Bean
        UsageRecordRepository usageRecordRepository() {
            UsageRecordRepository repo = mock(UsageRecordRepository.class);
            when(repo.saveAndFlush(any(UsageRecord.class))).thenAnswer(inv -> {
                UsageRecord r = inv.getArgument(0);
                RECORDS.put(r.getTenantId() + "|" + r.getIdempotencyKey(), r);
                return r;
            });
            when(repo.findByTenantIdAndIdempotencyKey(any(UUID.class), anyString())).thenAnswer(inv -> {
                UUID t = inv.getArgument(0);
                String key = inv.getArgument(1);
                return Optional.ofNullable(RECORDS.get(t + "|" + key));
            });
            when(repo.findByTenantIdAndSubscriptionIdOrderByWindowStartAscIdAsc(any(UUID.class), anyString()))
                    .thenAnswer(inv -> {
                        UUID t = inv.getArgument(0);
                        String sub = inv.getArgument(1);
                        return RECORDS.values().stream()
                                .filter(r -> t.equals(r.getTenantId()) && sub.equals(r.getSubscriptionId()))
                                .sorted(Comparator.comparing((UsageRecord usageRecord) -> usageRecord.getWindowStart()))
                                .toList();
                    });
            return repo;
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        App.METERS.clear();
        App.RECORDS.clear();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("anonymous requests receive 401 on all meter and usage-record endpoints")
    void anonymousIs401() throws Exception {
        mvc.perform(post(UsageIngestionController.METERS_PATH).contentType(MediaType.APPLICATION_JSON).content(METER_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(UsageIngestionController.METERS_PATH))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH).contentType(MediaType.APPLICATION_JSON).content(USAGE_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(UsageIngestionController.USAGE_RECORDS_PATH + "?subscriptionId=SUB-SEC-1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("non-Admin roles and roleless tokens receive 403 on all meter and usage-record endpoints")
    void nonAdminRolesAre403() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "InstalledBase.Read"}) {
            String bearer = TestTokens.user("user-" + role, role).tenant(TENANT_A).bearer();
            assertAllFourForbidden(bearer);
        }
        assertAllFourForbidden(TestTokens.service("quote-service", "Internal.Invoke").tenant(TENANT_A).bearer());
        assertAllFourForbidden(TestTokens.user("norole").tenant(TENANT_A).bearer());
    }

    @Test
    @DisplayName("Admin with blank or non-UUID JWT tid receives 403 TENANT_REQUIRED (never falls back to body tenantId)")
    void invalidOrMissingTidIs403TenantRequired() throws Exception {
        for (String badTid : new String[]{"", "   ", "not-a-uuid"}) {
            String bearer = TestTokens.user("alice", "Admin").tenant(badTid).bearer();
            mvc.perform(post(UsageIngestionController.METERS_PATH)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(METER_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(get(UsageIngestionController.METERS_PATH)
                            .header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(USAGE_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(get(UsageIngestionController.USAGE_RECORDS_PATH + "?subscriptionId=SUB-SEC-1")
                            .header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
    }

    @Test
    @DisplayName("Admin creates meters and ingests usage pinned to JWT tid; another tenant never sees them")
    void adminEndToEndAndCrossTenantIsolation() throws Exception {
        String adminA = TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer();
        String adminB = TestTokens.user("bob", "Admin").tenant(TENANT_B).bearer();

        // Create meter in Tenant A (body tenantId is ignored; JWT tid is authoritative)
        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(METER_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_A));

        // Initial ingest -> 201 Created
        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(USAGE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_A))
                .andExpect(jsonPath("$.data.replayed").value(false));

        // Identical retry -> 200 OK replayed=true
        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(USAGE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.replayed").value(true));

        // Tenant B sees zero meters and zero usage records
        mvc.perform(get(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        mvc.perform(get(UsageIngestionController.USAGE_RECORDS_PATH + "?subscriptionId=SUB-SEC-1")
                        .header(HttpHeaders.AUTHORIZATION, adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    private void assertAllFourForbidden(String bearer) throws Exception {
        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(METER_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(USAGE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(UsageIngestionController.USAGE_RECORDS_PATH + "?subscriptionId=SUB-SEC-1")
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
    }
}
