package com.opencrm.pricing.optimization;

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

/** Advice is derived from Finance cost, so it is {@code Admin} only, like the cost basis. */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PriceOptimizationSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("price optimization API: Admin only, outside dev")
class PriceOptimizationSecurityTest {

    private static final String OPTIMIZE = "/api/v1/pricing/optimize";

    /** Not a stereotype, so component scanning elsewhere never picks it up. */
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, PriceOptimizationSecurityConfiguration.class})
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
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(post(OPTIMIZE)).andExpect(status().isUnauthorized());
    }

    @Test
    void sellersApproversAndServicesAreForbidden() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            mvc.perform(post(OPTIMIZE).header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", role).bearer()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(OPTIMIZE)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("ai-service", "Internal.Invoke").bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminIsAllowedAndOtherPricingApisAreUnchanged() throws Exception {
        mvc.perform(post(OPTIMIZE).header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").bearer()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/pricing/simulate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", "CPQ.User").bearer()))
                .andExpect(status().isOk());
    }
}
