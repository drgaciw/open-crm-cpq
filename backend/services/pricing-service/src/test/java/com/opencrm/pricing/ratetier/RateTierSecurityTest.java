package com.opencrm.pricing.ratetier;

import com.opencrm.pricing.config.GlobalExceptionHandler;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
 * DRG-337 RBAC, JWT {@code tid} enforcement, and cross-tenant isolation tests running the real
 * ADR-016 security chain in {@code jwt} mode with real signed RS256 tokens.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = RateTierSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-337 rate-tier API: RBAC, JWT tid required, and cross-tenant 404")
class RateTierSecurityTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String TENANT_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String BASE = RateTierController.PATH;

    private static final String CREATE_BODY = """
            {
              "tenantId": "spoofed-tenant-from-body",
              "productExternalId": "SKU-USAGE-1",
              "metricCode": "API_CALL",
              "currencyCode": "USD",
              "tierModel": "GRADUATED",
              "unitOfMeasure": "CALL",
              "validFrom": "2026-01-01",
              "validTo": "2026-12-31",
              "tiers": [
                {"tierOrder": 1, "lowerBound": 0, "upperBound": 100, "unitRate": 1.0000, "flatFee": 0.00},
                {"tierOrder": 2, "lowerBound": 100, "upperBound": null, "unitRate": 0.5000, "flatFee": 0.00}
              ]
            }
            """;

    private static final String EVALUATE_BODY_BY_KEY = """
            {
              "tenantId": "spoofed-tenant-from-body",
              "productExternalId": "SKU-USAGE-1",
              "metricCode": "API_CALL",
              "currencyCode": "USD",
              "asOfDate": "2026-06-15",
              "estimatedQuantity": 200
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            RateTierSecurityConfiguration.class,
            RateTierController.class,
            RateTierService.class,
            GlobalExceptionHandler.class
    })
    static class App {
        static final Map<String, RateTierSchedule> STORE = new ConcurrentHashMap<>();

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-06-15T12:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        RateTierScheduleRepository rateTierScheduleRepository() {
            RateTierScheduleRepository repo = mock(RateTierScheduleRepository.class);
            when(repo.saveAndFlush(any(RateTierSchedule.class))).thenAnswer(inv -> {
                RateTierSchedule s = inv.getArgument(0);
                if (s.getUuid() == null) {
                    s.setUuid(UUID.randomUUID().toString());
                }
                STORE.put(s.getUuid(), s);
                return s;
            });
            when(repo.findByUuidAndTenantIdAndDeletedFalse(anyString(), anyString())).thenAnswer(inv -> {
                String uuid = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                RateTierSchedule found = STORE.get(uuid);
                if (found != null && !found.isDeleted() && tenantId.equals(found.getTenantId())) {
                    return Optional.of(found);
                }
                return Optional.empty();
            });
            when(repo.findLiveByKey(anyString(), anyString(), anyString(), anyString())).thenAnswer(inv -> {
                String t = inv.getArgument(0);
                String p = inv.getArgument(1);
                String m = inv.getArgument(2);
                String c = inv.getArgument(3);
                return STORE.values().stream()
                        .filter(s -> !s.isDeleted()
                                && t.equals(s.getTenantId())
                                && p.equals(s.getProductExternalId())
                                && m.equals(s.getMetricCode())
                                && c.equals(s.getCurrencyCode()))
                        .toList();
            });
            when(repo.findEffective(anyString(), anyString(), anyString(), anyString(), any(LocalDate.class)))
                    .thenAnswer(inv -> {
                        String t = inv.getArgument(0);
                        String p = inv.getArgument(1);
                        String m = inv.getArgument(2);
                        String c = inv.getArgument(3);
                        LocalDate asOf = inv.getArgument(4);
                        return STORE.values().stream()
                                .filter(s -> !s.isDeleted()
                                        && t.equals(s.getTenantId())
                                        && p.equals(s.getProductExternalId())
                                        && m.equals(s.getMetricCode())
                                        && c.equals(s.getCurrencyCode())
                                        && !s.getValidFrom().isAfter(asOf)
                                        && (s.getValidTo() == null || !s.getValidTo().isBefore(asOf)))
                                .findFirst();
                    });
            return repo;
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;
    private String seededTenantAUuid;

    @BeforeEach
    void setUp() {
        App.STORE.clear();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();

        RateTierSchedule seeded = RateTierSchedule.builder()
                .uuid("22222222-2222-4222-8222-222222222222")
                .tenantId(TENANT_A)
                .productExternalId("SKU-USAGE-1")
                .metricCode("API_CALL")
                .currencyCode("USD")
                .tierModel(RateTierModel.GRADUATED)
                .unitOfMeasure("CALL")
                .validFrom(LocalDate.of(2026, 1, 1))
                .validTo(LocalDate.of(2026, 12, 31))
                .scheduleVersion(1)
                .build();
        seeded.addTier(RateTier.builder()
                .tierOrder(1).lowerBound(BigDecimal.ZERO).upperBound(new BigDecimal("100"))
                .unitRate(new BigDecimal("1.0000")).flatFee(BigDecimal.ZERO).build());
        seeded.addTier(RateTier.builder()
                .tierOrder(2).lowerBound(new BigDecimal("100")).upperBound(null)
                .unitRate(new BigDecimal("0.5000")).flatFee(BigDecimal.ZERO).build());
        App.STORE.put(seeded.getUuid(), seeded);
        seededTenantAUuid = seeded.getUuid();
    }

    @Test
    @DisplayName("anonymous callers receive 401 on all rate-tier endpoints")
    void anonymousIs401() throws Exception {
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/" + seededTenantAUuid))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/resolve?productExternalId=SKU-USAGE-1&metricCode=API_CALL&currencyCode=USD"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/evaluate").contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY_BY_KEY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("POST create is Admin-only; commercial roles and Internal.Invoke are 403 on create and 200 on read/evaluate")
    void rbacMatrix() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("user-" + role, role).tenant(TENANT_A).bearer();
            mvc.perform(post(BASE)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(CREATE_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(get(BASE + "/" + seededTenantAUuid)
                            .header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value(TENANT_A));
            mvc.perform(get(BASE + "/resolve?productExternalId=SKU-USAGE-1&metricCode=API_CALL&currencyCode=USD")
                            .header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
            mvc.perform(post(BASE + "/evaluate")
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(EVALUATE_BODY_BY_KEY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalAmount").value(150.00));
        }

        // Service token with Internal.Invoke: 403 on create, 200 on read/resolve/evaluate
        String internalBearer = TestTokens.service("quote-service", "Internal.Invoke").tenant(TENANT_A).bearer();
        mvc.perform(post(BASE)
                        .header(HttpHeaders.AUTHORIZATION, internalBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREATE_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/" + seededTenantAUuid)
                        .header(HttpHeaders.AUTHORIZATION, internalBearer))
                .andExpect(status().isOk());
        mvc.perform(post(BASE + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, internalBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EVALUATE_BODY_BY_KEY))
                .andExpect(status().isOk());

        // No-role token: 403 everywhere
        String noRoleBearer = TestTokens.user("norole").tenant(TENANT_A).bearer();
        mvc.perform(get(BASE + "/" + seededTenantAUuid).header(HttpHeaders.AUTHORIZATION, noRoleBearer))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, noRoleBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EVALUATE_BODY_BY_KEY))
                .andExpect(status().isForbidden());

        // Admin can create (ignoring body tenantId and pinning JWT tid)
        String adminTenantB = TestTokens.user("alice", "Admin").tenant(TENANT_B).bearer();
        mvc.perform(post(BASE)
                        .header(HttpHeaders.AUTHORIZATION, adminTenantB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_B));
    }

    @Test
    @DisplayName("missing or blank JWT tid returns 403 TENANT_REQUIRED on every endpoint and never falls back to body tenantId")
    void missingOrBlankTidIs403TenantRequired() throws Exception {
        for (String blankTid : new String[]{"", "   "}) {
            String adminNoTid = TestTokens.user("alice", "Admin").tenant(blankTid).bearer();
            mvc.perform(post(BASE)
                            .header(HttpHeaders.AUTHORIZATION, adminNoTid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(CREATE_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(get(BASE + "/" + seededTenantAUuid)
                            .header(HttpHeaders.AUTHORIZATION, adminNoTid))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(get(BASE + "/resolve?productExternalId=SKU-USAGE-1&metricCode=API_CALL&currencyCode=USD")
                            .header(HttpHeaders.AUTHORIZATION, adminNoTid))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            mvc.perform(post(BASE + "/evaluate")
                            .header(HttpHeaders.AUTHORIZATION, adminNoTid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(EVALUATE_BODY_BY_KEY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
    }

    @Test
    @DisplayName("cross-tenant lookup and evaluation return 404 (never leak another tenant's schedule)")
    void crossTenantReturns404() throws Exception {
        String tenantBUser = TestTokens.user("mallory", "CPQ.User").tenant(TENANT_B).bearer();

        mvc.perform(get(BASE + "/" + seededTenantAUuid)
                        .header(HttpHeaders.AUTHORIZATION, tenantBUser))
                .andExpect(status().isNotFound());

        mvc.perform(get(BASE + "/resolve?productExternalId=SKU-USAGE-1&metricCode=API_CALL&currencyCode=USD")
                        .header(HttpHeaders.AUTHORIZATION, tenantBUser))
                .andExpect(status().isNotFound());

        mvc.perform(post(BASE + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, tenantBUser)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduleUuid":"%s","estimatedQuantity":200}
                                """.formatted(seededTenantAUuid)))
                .andExpect(status().isNotFound());

        mvc.perform(post(BASE + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, tenantBUser)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EVALUATE_BODY_BY_KEY))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("W66.1: POST /rate-tiers & /evaluate round-trip v2 KWD (12.346) / JPY (3023) and reject KWD under v1")
    void versionedRoundingHttpRoundTripAndFailClosedUnsupportedCombo() throws Exception {
        String tenantAAdmin = TestTokens.user("admin-a", "Admin").tenant(TENANT_A).bearer();
        String tenantARep = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A).bearer();

        // 1. KWD under default v1 fails closed 400 INVALID_RATE_TIER_SCHEDULE
        mvc.perform(post(BASE)
                        .header(HttpHeaders.AUTHORIZATION, tenantAAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productExternalId": "SKU-KWD-V1",
                                  "metricCode": "API_CALL",
                                  "currencyCode": "KWD",
                                  "tierModel": "GRADUATED",
                                  "validFrom": "2026-01-01",
                                  "tiers": [{"tierOrder":1,"lowerBound":0,"unitRate":12.3456,"flatFee":0}]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(RateTierEvaluator.INVALID_SCHEDULE_CODE));

        // 2. KWD under v2 creates cleanly and evaluates 12.3456 -> 12.346
        mvc.perform(post(BASE)
                        .header(HttpHeaders.AUTHORIZATION, tenantAAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productExternalId": "SKU-KWD-V2",
                                  "metricCode": "API_CALL",
                                  "currencyCode": "KWD",
                                  "tierModel": "GRADUATED",
                                  "validFrom": "2026-01-01",
                                  "roundingPolicyVersion": "v2",
                                  "tiers": [{"tierOrder":1,"lowerBound":0,"unitRate":12.3456,"flatFee":0}]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.roundingPolicyVersion").value("v2"));

        mvc.perform(post(BASE + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, tenantARep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productExternalId": "SKU-KWD-V2",
                                  "metricCode": "API_CALL",
                                  "currencyCode": "KWD",
                                  "asOfDate": "2026-06-15",
                                  "estimatedQuantity": 1
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roundingPolicyVersion").value("v2"))
                .andExpect(jsonPath("$.data.totalAmount").value(12.346));

        // 3. JPY under v2 creates cleanly and evaluates 3023.4875 -> 3023
        mvc.perform(post(BASE)
                        .header(HttpHeaders.AUTHORIZATION, tenantAAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productExternalId": "SKU-JPY-V2",
                                  "metricCode": "API_CALL",
                                  "currencyCode": "JPY",
                                  "tierModel": "GRADUATED",
                                  "validFrom": "2026-01-01",
                                  "roundingPolicyVersion": "v2",
                                  "tiers": [{"tierOrder":1,"lowerBound":0,"unitRate":3023.4875,"flatFee":0}]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.roundingPolicyVersion").value("v2"));

        mvc.perform(post(BASE + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, tenantARep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productExternalId": "SKU-JPY-V2",
                                  "metricCode": "API_CALL",
                                  "currencyCode": "JPY",
                                  "asOfDate": "2026-06-15",
                                  "estimatedQuantity": 1
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roundingPolicyVersion").value("v2"))
                .andExpect(jsonPath("$.data.totalAmount").value(3023));

        // 4. Persisted pre-V27 legacy v1 JPY schedule in repository MUST still replay signed scale-2 (3023.49)
        String legacyJpyUuid = "33333333-3333-4333-8333-333333333333";
        RateTierSchedule legacyJpy = RateTierSchedule.builder()
                .uuid(legacyJpyUuid)
                .tenantId(TENANT_A)
                .productExternalId("SKU-LEGACY-JPY")
                .metricCode("API_CALL")
                .currencyCode("JPY")
                .tierModel(RateTierModel.GRADUATED)
                .validFrom(LocalDate.of(2026, 1, 1))
                .scheduleVersion(1)
                .roundingPolicyVersion(RateTierEvaluator.ROUNDING_POLICY_V1)
                .build();
        legacyJpy.addTier(RateTier.builder()
                .tierOrder(1)
                .lowerBound(BigDecimal.ZERO)
                .unitRate(new BigDecimal("3023.4875"))
                .flatFee(BigDecimal.ZERO.setScale(2))
                .build());
        App.STORE.put(legacyJpyUuid, legacyJpy);

        mvc.perform(post(BASE + "/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, tenantARep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduleUuid":"%s","asOfDate":"2026-06-15","estimatedQuantity":1}
                                """.formatted(legacyJpyUuid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roundingPolicyVersion").value("v1"))
                .andExpect(jsonPath("$.data.totalAmount").value(3023.49));
    }
}
