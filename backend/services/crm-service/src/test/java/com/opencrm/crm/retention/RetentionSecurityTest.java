package com.opencrm.crm.retention;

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
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-313: retention policy and legal hold routes are ADR-016 {@code Admin} only in {@code jwt} mode. Runs the real
 * chain with signed tokens; a catch-all probe answers 200, so the status codes come from the chain alone.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = RetentionSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-313 retention and legal hold API: Admin only, outside dev")
class RetentionSecurityTest {

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, RetentionSecurityConfiguration.class})
    static class ProbeApp {
        @Bean
        RouterFunction<ServerResponse> catchAllProbe() {
            return RouterFunctions.route(RequestPredicates.all(), request -> ServerResponse.ok().body("ok"));
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void buildMockMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("anonymous is 401")
    void anonymous() throws Exception {
        mvc.perform(get("/api/v1/retention/legal-holds")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("sellers and approval tiers are 403 on every retention route")
    void nonAdmin() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("bob", role).bearer();
            assertEveryRouteRefused(bearer);
        }
    }

    @Test
    @DisplayName("a service token (Internal.Invoke) is 403 on every retention route")
    void serviceTokenRefusedEverywhere() throws Exception {
        assertEveryRouteRefused(TestTokens.service("quote-service", "Internal.Invoke").bearer());
    }

    private void assertEveryRouteRefused(String bearer) throws Exception {
        mvc.perform(get("/api/v1/retention/policies").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/retention/policies/CONTACT").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/retention/legal-holds").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/retention/legal-holds").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/retention/legal-holds/h/release").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin may manage retention and holds")
    void admin() throws Exception {
        String bearer = TestTokens.user("alice", "Admin").bearer();
        mvc.perform(get("/api/v1/retention/legal-holds").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/retention/legal-holds").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("the rule is scoped: other CRM APIs still accept a CPQ.User token")
    void otherApisUnchanged() throws Exception {
        mvc.perform(get("/api/v1/contacts")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", "CPQ.User").bearer()))
                .andExpect(status().isOk());
    }
}
