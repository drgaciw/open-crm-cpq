package com.opencrm.contract.restructure;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.restructure.RestructurePlanDtos.PlannedRestructureUnit;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructurePlanResponse;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureUnitKind;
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

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = RestructureAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-559 /api/v1/contracts/restructure/plan RS256 RBAC & tid tests")
class RestructureAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID PRIOR_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final String PLAN_PATH = RestructurePlanController.PATH + "/plan";
    private static final String BODY = """
            {
              "intent": "RESTRUCTURE",
              "priorAgreementId": "33333333-3333-4333-8333-333333333333",
              "effectiveDate": "2026-07-01",
              "creditPolicyRef": "DRG-573:v1",
              "lines": []
            }
            """;

    private static final RestructurePlanService SERVICE = mock(RestructurePlanService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            RestructureSecurityConfiguration.class,
            RestructurePlanController.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean RestructurePlanService restructurePlanService() { return SERVICE; }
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
        when(SERVICE.plan(any(), any())).thenReturn(new RestructurePlanResponse(
                AmendmentIntent.RESTRUCTURE, PRIOR_ID, "C-ONPREM-1",
                LocalDate.of(2026, 7, 1), "DRG-573:v1", false, true,
                List.of(
                        new PlannedRestructureUnit(1, null, RestructureUnitKind.CREATE_SAAS_SUBSCRIPTION, "SKU-CU", LocalDate.of(2026, 7, 1)),
                        new PlannedRestructureUnit(2, 1, RestructureUnitKind.END_MAINTENANCE, "LINE-M", LocalDate.of(2026, 7, 1)),
                        new PlannedRestructureUnit(3, 2, RestructureUnitKind.REVOKE_PERPETUAL_ENTITLEMENT, "LINE-P", LocalDate.of(2026, 9, 30)))));
    }

    @Test
    @DisplayName("anonymous 401, roleless 403, missing tid 403 TENANT_REQUIRED, commercial roles 200")
    void rbacAndTidMatrix() throws Exception {
        mvc.perform(post(PLAN_PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());

        String noRole = TestTokens.user("bob").tenant(TENANT_A.toString()).bearer();
        mvc.perform(post(PLAN_PATH).header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());

        String missingTid = TestTokens.user("alice", "CPQ.User").tenant("").bearer();
        mvc.perform(post(PLAN_PATH).header(HttpHeaders.AUTHORIZATION, missingTid)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            String bearer = TestTokens.user("u-" + role, role).tenant(TENANT_A.toString()).bearer();
            mvc.perform(post(PLAN_PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.s4ExecutionHeld").value(true))
                    .andExpect(jsonPath("$.data.units.length()").value(3));
        }

        mvc.perform(delete(RestructurePlanController.PATH)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("rep", "CPQ.User").tenant(TENANT_A.toString()).bearer()))
                .andExpect(status().isForbidden());
    }
}
