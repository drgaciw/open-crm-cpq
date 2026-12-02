package com.opencrm.pricing.contracted;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RecordContractedPrice is {@code Admin} only; GetContractedPrice only needs authentication. Runs the real chain in
 * {@code jwt} mode with real signed tokens; a catch-all probe answers 200, so the status codes come from the chain
 * alone.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ContractedPriceSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("contracted price API: recording is Admin only, outside dev")
class ContractedPriceSecurityTest {

    private static final String RECORD = "/api/v1/pricing/contracted-prices";
    private static final String RESOLVE = RECORD + "/resolve";

    /** Not a stereotype, so component scanning elsewhere never picks it up. */
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ContractedPriceSecurityConfiguration.class})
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
    @DisplayName("anonymous is 401 for recording and lookup")
    void anonymous() throws Exception {
        mvc.perform(post(RECORD)).andExpect(status().isUnauthorized());
        mvc.perform(get(RESOLVE)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("CPQ.User, DealDesk, SalesVP and CFO cannot record, but can look up")
    void nonAdminRoles() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("bob", role).bearer();
            mvc.perform(post(RECORD).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(get(RESOLVE).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("a service token with Internal.Invoke cannot record")
    void serviceTokenCannotRecord() throws Exception {
        mvc.perform(post(RECORD)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Internal.Invoke").bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin records and looks up")
    void adminIsAllowed() throws Exception {
        String bearer = TestTokens.user("alice", "Admin").bearer();
        mvc.perform(post(RECORD).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isOk());
        mvc.perform(get(RESOLVE).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("the rule is scoped: other pricing POSTs still accept a CPQ.User token")
    void otherApisUnchanged() throws Exception {
        mvc.perform(post("/api/v1/pricing/execute")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", "CPQ.User").bearer()))
                .andExpect(status().isOk());
    }
}
