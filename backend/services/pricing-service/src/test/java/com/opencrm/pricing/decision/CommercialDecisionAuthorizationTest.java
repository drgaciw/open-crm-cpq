package com.opencrm.pricing.decision;

import com.opencrm.pricing.config.GlobalExceptionHandler;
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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-612 {@link CommercialDecisionController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CommercialDecisionAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class CommercialDecisionAuthorizationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String CONFIRM_BODY = """
            {
              "idempotencyKey": "rbac-confirm-1",
              "quoteId": "Q-1",
              "quoteLineId": "QL-1",
              "policyId": "POL-1",
              "policyVersion": "v1",
              "pricingMode": "RENEWAL_EXIT_RATE",
              "scheduleRevision": 1,
              "currencyCode": "USD",
              "confirmedUnitPrice": 100.0000,
              "confirmedExtendedAmount": 1000.0000,
              "inputsJson": {"qty": 10},
              "outputsJson": {"net": 1000},
              "explanationsJson": ["RENEWAL_EXIT_RATE"]
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            CommercialDecisionSecurityConfiguration.class,
            CommercialDecisionSnapshotService.class,
            CommercialDecisionController.class
    })
    static class App {
        @Bean
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-12-08T15:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        CommercialDecisionSnapshotRepository inMemoryRepo() {
            Map<UUID, CommercialDecisionSnapshot> byId = new ConcurrentHashMap<>();
            Map<String, CommercialDecisionSnapshot> byKey = new ConcurrentHashMap<>();
            CommercialDecisionSnapshotRepository repo = mock(CommercialDecisionSnapshotRepository.class);
            when(repo.saveAndFlush(any(CommercialDecisionSnapshot.class))).thenAnswer(inv -> {
                CommercialDecisionSnapshot s = inv.getArgument(0);
                byId.put(s.getId(), s);
                byKey.put(s.getTenantId() + "::" + s.getIdempotencyKey(), s);
                return s;
            });
            when(repo.findByTenantIdAndIdempotencyKey(any(), any())).thenAnswer(inv -> {
                String key = inv.getArgument(0) + "::" + inv.getArgument(1);
                return Optional.ofNullable(byKey.get(key));
            });
            when(repo.findByIdAndTenantId(any(), any())).thenAnswer(inv -> {
                CommercialDecisionSnapshot found = byId.get(inv.getArgument(0));
                if (found != null && found.getTenantId().equals(inv.getArgument(1))) {
                    return Optional.of(found);
                }
                return Optional.empty();
            });
            return repo;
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
    }

    @Test
    void enforcesRbacAndJwtTenantOnConfirmReadAndVerify() throws Exception {
        String confirmPath = CommercialDecisionController.PATH + "/confirm";

        // Anonymous -> 401
        mvc.perform(post(confirmPath).contentType(MediaType.APPLICATION_JSON).content(CONFIRM_BODY))
                .andExpect(status().isUnauthorized());

        // Roleless -> 403
        mvc.perform(post(confirmPath)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("nobody").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(CONFIRM_BODY))
                .andExpect(status().isForbidden());

        // Missing tid -> 403 TENANT_REQUIRED
        mvc.perform(post(confirmPath)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").tenant("").bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(CONFIRM_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(CommercialDecisionSnapshotService.TENANT_REQUIRED));

        // Commercial role confirms (201)
        String rep = TestTokens.user("rep-1", "CPQ.User").tenant(TENANT_A).bearer();
        String responseBody = mvc.perform(post(confirmPath)
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON).content(CONFIRM_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.idempotentReplay").value(false))
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_A))
                .andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(responseBody, "$.data.id");

        // Internal.Invoke replays (200), reads (200), and verifies digest (200)
        String svc = TestTokens.service("quote-service", "Internal.Invoke").tenant(TENANT_A).bearer();
        mvc.perform(post(confirmPath)
                        .header(HttpHeaders.AUTHORIZATION, svc)
                        .contentType(MediaType.APPLICATION_JSON).content(CONFIRM_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.idempotentReplay").value(true));

        mvc.perform(get(CommercialDecisionController.PATH + "/" + id)
                        .header(HttpHeaders.AUTHORIZATION, svc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id));

        mvc.perform(post(CommercialDecisionController.PATH + "/" + id + "/verify-digest")
                        .header(HttpHeaders.AUTHORIZATION, svc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.digestValid").value(true));

        // Non-Admin DELETE hits Admin catch-all -> 403
        mvc.perform(delete(CommercialDecisionController.PATH + "/" + id)
                        .header(HttpHeaders.AUTHORIZATION, rep))
                .andExpect(status().isForbidden());
    }
}
