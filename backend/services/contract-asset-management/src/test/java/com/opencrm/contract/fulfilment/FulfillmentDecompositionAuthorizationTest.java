package com.opencrm.contract.fulfilment;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentResponse;
import com.opencrm.security.CurrentActor;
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

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = FulfillmentDecompositionAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-578 /api/v1/contracts/fulfilment-decomposition RS256 RBAC & tid tests")
class FulfillmentDecompositionAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID DOC_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String DECOMPOSE_PATH = FulfillmentDecompositionController.PATH + "/decompose";
    private static final String LIST_PATH = FulfillmentDecompositionController.PATH + "/documents/" + DOC_ID;
    private static final String BODY = """
            {
              "documentId": "22222222-2222-4222-8222-222222222222",
              "units": [
                {
                  "unitNo": 1,
                  "licenseModel": "SUBSCRIPTION",
                  "actionCode": "ADD"
                }
              ]
            }
            """;

    private static final FulfillmentDecompositionService SERVICE = mock(FulfillmentDecompositionService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            FulfillmentDecompositionSecurityConfiguration.class,
            FulfillmentDecompositionController.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean
        FulfillmentDecompositionService fulfillmentDecompositionService() {
            return SERVICE;
        }

        @Bean
        CurrentActor currentActor() {
            return new CurrentActor("service:contract-asset-management", false);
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
        when(SERVICE.decomposeAndPersist(any(), any(), any())).thenReturn(
                new DecomposeFulfillmentResponse(DOC_ID, List.of(), List.of(), 0, false, false));
        when(SERVICE.listByDocument(any(), any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("anonymous 401, roleless 403, missing tid 403 TENANT_REQUIRED, commercial roles 200, DELETE catch-all Admin-only")
    void rbacAndTidMatrix() throws Exception {
        mvc.perform(post(DECOMPOSE_PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(LIST_PATH))
                .andExpect(status().isUnauthorized());

        String noRole = TestTokens.user("bob").tenant(TENANT_A.toString()).bearer();
        mvc.perform(post(DECOMPOSE_PATH).header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(LIST_PATH).header(HttpHeaders.AUTHORIZATION, noRole))
                .andExpect(status().isForbidden());

        String missingTid = TestTokens.user("alice", "CPQ.User").tenant("").bearer();
        mvc.perform(post(DECOMPOSE_PATH).header(HttpHeaders.AUTHORIZATION, missingTid)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        mvc.perform(get(LIST_PATH).header(HttpHeaders.AUTHORIZATION, missingTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            String bearer = TestTokens.user("u-" + role, role).tenant(TENANT_A.toString()).bearer();
            mvc.perform(post(DECOMPOSE_PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.erpSyncDispatched").value(false))
                    .andExpect(jsonPath("$.data.orderServiceCalled").value(false));
            mvc.perform(get(LIST_PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
        }

        // Catch-all DELETE refused for non-Admin
        mvc.perform(delete(FulfillmentDecompositionController.PATH)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("rep", "CPQ.User").tenant(TENANT_A.toString()).bearer()))
                .andExpect(status().isForbidden());
    }
}
