package com.opencrm.document.config;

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
import org.springframework.test.web.servlet.RequestBuilder;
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
 * DRG-959 clause library role rules, on the real {@code libs/security} chain in {@code jwt} mode with this service's
 * {@code application.yml} and real signed tokens. A catch-all probe answers 200, so every status comes from the chain.
 * The role mapping is a proposal pending owner decision.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ClauseSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("clause library: role rules outside dev")
class ClauseSecurityTest {

    private static final String BASE = "/api/v1/documents/clauses";

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ClauseSecurityConfiguration.class})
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
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private RequestBuilder add(String bearer) { return post(BASE).header(HttpHeaders.AUTHORIZATION, bearer); }
    private RequestBuilder revise(String bearer) { return post(BASE + "/5/versions").header(HttpHeaders.AUTHORIZATION, bearer); }
    private RequestBuilder approve(String bearer) { return post(BASE + "/versions/10/approve").header(HttpHeaders.AUTHORIZATION, bearer); }
    private RequestBuilder retire(String bearer) { return post(BASE + "/versions/10/retire").header(HttpHeaders.AUTHORIZATION, bearer); }

    private static String user(String... roles) { return TestTokens.user("bob", roles).bearer(); }

    @Test
    @DisplayName("anonymous is 401 on every write route")
    void anonymous() throws Exception {
        mvc.perform(post(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/5/versions")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/versions/10/approve")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/versions/10/retire")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("a role-less user, CPQ.User, an unknown role and a service token are 403 on add, revise, approve and retire")
    void lowRolesAreForbidden() throws Exception {
        String[] callers = {TestTokens.user("bob").bearer(), user("CPQ.User"), user("Some.Unknown"),
                TestTokens.service("quote-service", "Internal.Invoke").bearer()};
        for (String bearer : callers) {
            mvc.perform(add(bearer)).andExpect(status().isForbidden());
            mvc.perform(revise(bearer)).andExpect(status().isForbidden());
            mvc.perform(approve(bearer)).andExpect(status().isForbidden());
            mvc.perform(retire(bearer)).andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("DealDesk may add and revise but not approve or retire")
    void dealDeskAuthorsOnly() throws Exception {
        mvc.perform(add(user("DealDesk"))).andExpect(status().isOk());
        mvc.perform(revise(user("DealDesk"))).andExpect(status().isOk());
        mvc.perform(approve(user("DealDesk"))).andExpect(status().isForbidden());
        mvc.perform(retire(user("DealDesk"))).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("SalesVP, CFO and Admin reach all four write routes")
    void approvalTiersAndAdmin() throws Exception {
        for (String role : new String[]{"SalesVP", "CFO", "Admin"}) {
            mvc.perform(add(user(role))).andExpect(status().isOk());
            mvc.perform(revise(user(role))).andExpect(status().isOk());
            mvc.perform(approve(user(role))).andExpect(status().isOk());
            mvc.perform(retire(user(role))).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("reads and the select preview stay open to any authenticated caller")
    void readsStayOpen() throws Exception {
        for (String bearer : new String[]{user("CPQ.User"), TestTokens.user("bob").bearer()}) {
            mvc.perform(get(BASE).header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isOk());
            mvc.perform(get(BASE + "/versions/10").header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isOk());
            mvc.perform(post(BASE + "/select").header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isOk());
        }
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    }
}
