package com.opencrm.configuration.config;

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
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DRG-427: ApplyDefaults is limited to the commercial roles. Runs the real chain with signed tokens; a catch-all probe
 * answers 200, so every status comes from the chain alone (a role-less caller is 403, not a swallowed 500). Roles
 * only: another tenant's {@code tid} never stands in for a role. Other session routes are unchanged.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ConfigurationRoleSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("configuration-engine ApplyDefaults: role check outside dev")
class ConfigurationRoleSecurityTest {

    private static final String DEFAULTS = "/api/v1/configurations/7/defaults";

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ConfigurationRoleSecurityConfiguration.class})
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

    private int call(HttpMethod method, String path, String bearer) throws Exception {
        var request = MockMvcRequestBuilders.request(method, path);
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("anonymous is 401")
    void anonymous() throws Exception {
        assertEquals(401, call(HttpMethod.POST, DEFAULTS, null));
    }

    @Test
    @DisplayName("a token with no app role is 403")
    void noRole() throws Exception {
        assertEquals(403, call(HttpMethod.POST, DEFAULTS, TestTokens.user("bob").bearer()));
    }

    @Test
    @DisplayName("another tenant's token with no role is 403; tid never grants a role")
    void foreignTenantNoRole() throws Exception {
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        assertEquals(403, call(HttpMethod.POST, DEFAULTS, other));
    }

    @Test
    @DisplayName("an unrelated role (Admin only) is 403; the four commercial roles pass")
    void rolesPass() throws Exception {
        assertEquals(403, call(HttpMethod.POST, DEFAULTS, TestTokens.user("bob", "Admin").bearer()));
        for (String role : ConfigurationRoleSecurityConfiguration.ROLES) {
            assertEquals(200, call(HttpMethod.POST, DEFAULTS, TestTokens.user("bob", role).bearer()), role);
        }
    }

    @Test
    @DisplayName("other session routes are unchanged: authentication only")
    void otherRoutesUnchanged() throws Exception {
        String roleless = TestTokens.user("bob").bearer();
        assertEquals(200, call(HttpMethod.POST, "/api/v1/configurations/7/validate", roleless));
        assertEquals(200, call(HttpMethod.GET, "/api/v1/configurations/7", roleless));
    }
}
