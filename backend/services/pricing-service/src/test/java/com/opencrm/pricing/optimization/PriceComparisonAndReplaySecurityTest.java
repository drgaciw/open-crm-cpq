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
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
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

import java.util.List;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies through the real ADR-016 Spring Security filter chain that all newly wired W65.2 comparison and
 * three-mode trace replay routes enforce 401 anonymous, 403 non-Admin, and 200 Admin.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PriceComparisonAndReplaySecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("W65.2 newly wired comparison & 3-mode replay routes: real security chain")
class PriceComparisonAndReplaySecurityTest {

    private record Route(HttpMethod method, String path) {
    }

    private static final List<Route> ROUTES = List.of(
            new Route(HttpMethod.POST, "/api/v1/pricing/optimize/compare"),
            new Route(HttpMethod.POST, "/api/v1/pricing/optimize/compare/revision"),
            new Route(HttpMethod.POST, "/api/v1/pricing/traces/42/replay/modes/STORED_EVIDENCE"),
            new Route(HttpMethod.POST, "/api/v1/pricing/traces/42/compare/43"),
            new Route(HttpMethod.GET, "/api/v1/pricing/traces/42/lines"));

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    @ComponentScan(basePackages = "com.opencrm.pricing", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class ProbeApp {
        @Bean
        RouterFunction<ServerResponse> catchAllProbe() {
            return RouterFunctions.route(RequestPredicates.all(), _ -> ServerResponse.ok().body("ok"));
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
    @DisplayName("anonymous gets 401, non-Admin roles & service tokens get 403, Admin gets 200")
    void enforcesAdminOnlyOnWiredComparisonAndTraceRoutes() throws Exception {
        for (Route route : ROUTES) {
            mvc.perform(MockMvcRequestBuilders.request(route.method(), route.path()))
                    .andExpect(status().isUnauthorized());
            for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
                mvc.perform(MockMvcRequestBuilders.request(route.method(), route.path())
                                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob", role).bearer()))
                        .andExpect(status().isForbidden());
            }
            mvc.perform(MockMvcRequestBuilders.request(route.method(), route.path())
                            .header(HttpHeaders.AUTHORIZATION,
                                    TestTokens.service("quote-service", "Internal.Invoke").bearer()))
                    .andExpect(status().isForbidden());
            mvc.perform(MockMvcRequestBuilders.request(route.method(), route.path())
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").bearer()))
                    .andExpect(status().isOk());
        }
    }
}
