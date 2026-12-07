package com.opencrm.pricing.execution;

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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-311: ReplayCalculation is an {@code Admin}-only operation in {@code jwt} mode. Runs the real chain with signed
 * tokens; a catch-all probe answers 200, so the status codes come from the chain alone.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CalculationTraceSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-311 replay API: Admin only, outside dev")
class CalculationTraceSecurityTest {

    private static final String REPLAY = CalculationTraceController.PATH + "/17/replay";

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, CalculationTraceSecurityConfiguration.class})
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
    @DisplayName("the path is the internal trace path")
    void path() {
        org.assertj.core.api.Assertions.assertThat(CalculationTraceController.PATH).isEqualTo("/api/v1/pricing/traces");
    }

    @Test
    @DisplayName("anonymous is 401")
    void anonymous() throws Exception {
        mvc.perform(post(REPLAY)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("sellers, approval tiers and service tokens are 403")
    void nonAdmin() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            mvc.perform(post(REPLAY).header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", role).bearer()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(REPLAY).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.service("quote-service", "Internal.Invoke").bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin may replay")
    void admin() throws Exception {
        mvc.perform(post(REPLAY).header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").bearer()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("the rule is scoped: execute still accepts a CPQ.User token")
    void otherApisUnchanged() throws Exception {
        mvc.perform(post("/api/v1/pricing/execute")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", "CPQ.User").bearer()))
                .andExpect(status().isOk());
    }
}
