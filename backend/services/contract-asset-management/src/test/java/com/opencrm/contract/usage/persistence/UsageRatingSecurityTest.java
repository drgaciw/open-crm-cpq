package com.opencrm.contract.usage.persistence;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.usage.ingestion.UsageRecordRepository;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = UsageRatingSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-471/569 usage-rating API: Admin writes, commercial reads, JWT tid required, cross-tenant 404")
class UsageRatingSecurityTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String TENANT_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String BASE = UsageRatingController.BASE_PATH;

    private static final String RATE_BODY = """
            {
              "tenantId": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
              "subscriptionId": "SUB-SEC-1",
              "contractId": "CTR-SEC-1",
              "billingPeriodStart": "2026-06-01",
              "billingPeriodEnd": "2026-06-30",
              "schedule": {
                "rateScheduleUuid": "sched-sec-1",
                "rateScheduleVersion": 1,
                "metricCode": "API_CALLS",
                "currencyCode": "USD",
                "tierModel": "GRADUATED",
                "tiers": [
                  {"tierOrder": 1, "lowerBound": 0, "upperBound": null, "unitRate": 1.0000, "flatFee": 0.00}
                ]
              }
            }
            """;

    private static final String TRUEUP_BODY = """
            {
              "tenantId": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
              "subscriptionId": "SUB-SEC-1",
              "metricCode": "API_CALLS",
              "currencyCode": "USD",
              "contractedEntitlement": 100,
              "assessmentDate": "2026-07-01",
              "snapshotId": "99999999-9999-4999-8999-999999999999",
              "candidatePolicies": [
                {
                  "policyId": "11111111-1111-4111-8111-111111111111",
                  "policyVersion": 1,
                  "scope": "DEFAULT",
                  "aggregation": "PEAK",
                  "measurementWindowMonths": 9,
                  "tolerancePct": 0,
                  "packSize": 1,
                  "overageUnitRate": 2.0000,
                  "backdatingRule": "NONE",
                  "trueDownRule": "NEVER"
                }
              ]
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            UsageRatingSecurityConfiguration.class,
            UsageRatingController.class,
            UsageRatingPersistenceService.class,
            GlobalExceptionHandler.class
    })
    static class App {
        static final Map<UUID, RatedUsagePeriod> RATED = new ConcurrentHashMap<>();

        @Bean
        UsageRecordRepository usageRecordRepository() {
            UsageRecordRepository repo = mock(UsageRecordRepository.class);
            when(repo.findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                    any(), anyString(), anyString(), any(), any())).thenReturn(List.of());
            when(repo.findByTenantIdAndSubscriptionIdAndMetricCodeOrderByWindowStartAscIdAsc(any(), anyString(), anyString()))
                    .thenReturn(List.of());
            when(repo.findByTenantIdAndSubscriptionIdOrderByWindowStartAscIdAsc(any(), anyString()))
                    .thenReturn(List.of());
            return repo;
        }

        @Bean
        RatedUsagePeriodRepository ratedUsagePeriodRepository() {
            RatedUsagePeriodRepository repo = mock(RatedUsagePeriodRepository.class);
            when(repo.saveAndFlush(any(RatedUsagePeriod.class))).thenAnswer(inv -> {
                RatedUsagePeriod p = inv.getArgument(0);
                RATED.put(p.getId(), p);
                return p;
            });
            when(repo.findByIdAndTenantId(any(UUID.class), any(UUID.class))).thenAnswer(inv -> {
                UUID id = inv.getArgument(0);
                UUID t = inv.getArgument(1);
                RatedUsagePeriod found = RATED.get(id);
                return found != null && t.equals(found.getTenantId()) ? Optional.of(found) : Optional.empty();
            });
            when(repo.findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
                    any(), anyString(), anyString(), any(), any())).thenReturn(Optional.empty());
            when(repo.findByTenantIdAndSubscriptionIdOrderByBillingPeriodStartAscIdAsc(any(), anyString()))
                    .thenAnswer(inv -> {
                        UUID t = inv.getArgument(0);
                        String sub = inv.getArgument(1);
                        return RATED.values().stream()
                                .filter(r -> t.equals(r.getTenantId()) && sub.equals(r.getSubscriptionId()))
                                .toList();
                    });
            return repo;
        }

        @Bean
        CapacityTrueUpAssessmentRepository capacityTrueUpAssessmentRepository() {
            CapacityTrueUpAssessmentRepository repo = mock(CapacityTrueUpAssessmentRepository.class);
            when(repo.saveAndFlush(any(CapacityTrueUpAssessment.class))).thenAnswer(inv -> inv.getArgument(0));
            when(repo.findByTenantIdAndSubscriptionIdOrderByAssessmentDateDescAssessedAtDesc(any(), anyString()))
                    .thenReturn(List.of());
            when(repo.findByTenantIdAndSnapshotId(any(), any())).thenReturn(Optional.empty());
            return repo;
        }

        @Bean
        OutboxUsageRatedEventPublisher outboxUsageRatedEventPublisher() {
            return mock(OutboxUsageRatedEventPublisher.class);
        }

        @Bean
        AuditTrailService auditTrailService() {
            AuditTrailService svc = mock(AuditTrailService.class);
            when(svc.append(any(AppendAuditEntryCommand.class)))
                    .thenReturn(AuditEntryDto.builder().entryHash("b".repeat(64)).build());
            return svc;
        }

        @Bean
        TrueUpSnapshotEvidenceLoader trueUpSnapshotEvidenceLoader() {
            TrueUpSnapshotEvidenceLoader loader = mock(TrueUpSnapshotEvidenceLoader.class);
            UUID snapshotId = UUID.fromString("99999999-9999-4999-8999-999999999999");
            TrueUpSnapshotEvidence evidence = new TrueUpSnapshotEvidence(
                    snapshotId,
                    UUID.fromString(TENANT_A),
                    UUID.fromString("11111111-1111-4111-8111-111111111111"),
                    "SUB-SEC-1",
                    "API_CALLS",
                    Instant.parse("2026-06-01T00:00:00Z"),
                    Instant.parse("2026-07-01T00:00:00Z"),
                    TrueUpSnapshotStatus.FROZEN,
                    "c".repeat(64),
                    false,
                    List.of(new TrueUpSnapshotEvidence.PinnedReading(
                            UUID.fromString("22222222-2222-4222-8222-222222222222"),
                            new BigDecimal("120"),
                            MeterReadingStatus.ATTESTED,
                            "a".repeat(64),
                            Instant.parse("2026-06-10T00:00:00Z"),
                            Instant.parse("2026-06-10T01:00:00Z"),
                            false,
                            null,
                            MeterReadingStatus.ATTESTED)));
            when(loader.requireEligible(any(), any(), any(), any(), any())).thenReturn(evidence);
            return loader;
        }
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CapacityTrueUpAssessmentRepository trueUpRepo;

    @Autowired
    private AuditTrailService auditTrailService;

    private MockMvc mvc;
    private UUID seededRatedId;

    @BeforeEach
    void setUp() {
        App.RATED.clear();
        clearInvocations(trueUpRepo, auditTrailService);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        seededRatedId = UUID.randomUUID();
        App.RATED.put(seededRatedId, RatedUsagePeriod.builder()
                .id(seededRatedId)
                .tenantId(UUID.fromString(TENANT_A))
                .subscriptionId("SUB-SEC-1")
                .metricCode("API_CALLS")
                .frozen(true)
                .build());
    }

    @Test
    @DisplayName("anonymous receives 401 on all usage-rating endpoints")
    void anonymousIs401() throws Exception {
        mvc.perform(post(BASE + "/rate").contentType(MediaType.APPLICATION_JSON).content(RATE_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/true-up").contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/true-up/preview").contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/summary?subscriptionId=SUB-SEC-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/rated/" + seededRatedId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("commercial roles cannot write (403) but can read (200); Admin can write and read; Internal.Invoke/no-role refused")
    void rbacMatrix() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("u-" + role, role).tenant(TENANT_A).bearer();
            mvc.perform(post(BASE + "/rate").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(RATE_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/true-up").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/true-up/preview").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value(TENANT_A));
            mvc.perform(get(BASE + "/summary?subscriptionId=SUB-SEC-1").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
            mvc.perform(get(BASE + "/rated/" + seededRatedId).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value(TENANT_A));
        }

        verify(trueUpRepo, never()).saveAndFlush(any());
        verify(auditTrailService, never()).append(any());

        // Roleless & Internal.Invoke -> 403 on reads, preview & writes
        for (String bearer : new String[]{
                TestTokens.user("norole").tenant(TENANT_A).bearer(),
                TestTokens.service("svc", "Internal.Invoke").tenant(TENANT_A).bearer()}) {
            mvc.perform(get(BASE + "/summary?subscriptionId=SUB-SEC-1").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/true-up/preview").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/rate").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(RATE_BODY))
                    .andExpect(status().isForbidden());
        }

        // Admin preview -> 200 pinned to JWT tid (still zero writes before Admin POST /rate or /true-up)
        String adminA = TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer();
        mvc.perform(post(BASE + "/true-up/preview").header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_A));
        verify(trueUpRepo, never()).saveAndFlush(any());
        verify(auditTrailService, never()).append(any());

        mvc.perform(post(BASE + "/true-up/snapshots/" + java.util.UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, adminA))
                .andExpect(status().isNotFound());

        // Admin writes -> 201 pinned to JWT tid (ignoring body tenantId)
        mvc.perform(post(BASE + "/rate").header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON).content(RATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_A));
        mvc.perform(post(BASE + "/true-up").header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_A));
    }

    @Test
    @DisplayName("blank or non-UUID JWT tid returns 403 TENANT_REQUIRED; cross-tenant rated/{id} returns 404")
    void tidRequiredAndCrossTenant404() throws Exception {
        for (String badTid : new String[]{"", "   ", "not-a-uuid"}) {
            String adminBad = TestTokens.user("alice", "Admin").tenant(badTid).bearer();
            mvc.perform(post(BASE + "/rate").header(HttpHeaders.AUTHORIZATION, adminBad)
                            .contentType(MediaType.APPLICATION_JSON).content(RATE_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(get(BASE + "/rated/" + seededRatedId).header(HttpHeaders.AUTHORIZATION, adminBad))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            String repBad = TestTokens.user("rep", "CPQ.User").tenant(badTid).bearer();
            mvc.perform(post(BASE + "/true-up/preview").header(HttpHeaders.AUTHORIZATION, repBad)
                            .contentType(MediaType.APPLICATION_JSON).content(TRUEUP_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }

        String userB = TestTokens.user("mallory", "CPQ.User").tenant(TENANT_B).bearer();
        mvc.perform(get(BASE + "/rated/" + seededRatedId).header(HttpHeaders.AUTHORIZATION, userB))
                .andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/summary?subscriptionId=SUB-SEC-1").header(HttpHeaders.AUTHORIZATION, userB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ratedPeriods").isEmpty());
    }
}
