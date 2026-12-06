package com.opencrm.pricing.config;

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

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DRG-963: pricing execute, price-lines, audit, waterfall, contracted-price resolve, customers, rules, rule sets,
 * currency rates, guidance bands and procedures were open to any authenticated token. Runs the real chain in
 * {@code jwt} mode with signed tokens; a catch-all probe answers 200, so every status comes from the chain alone.
 * Pricing stores no tenant, so the "other tenant" case checks that a {@code tid} claim never stands in for a role.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PricingRoleSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("pricing routes: role checks outside dev")
class PricingRoleSecurityTest {

    private record Route(HttpMethod method, String path) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static Route r(HttpMethod method, String path) {
        return new Route(method, path);
    }

    /** Execution routes: any commercial role and a service identity (quote-service relay fallback). */
    private static final List<Route> EXECUTION = List.of(
            r(HttpMethod.POST, "/api/v1/pricing/execute"),
            r(HttpMethod.POST, "/api/v1/pricing/price-lines"),
            r(HttpMethod.GET, "/api/v1/pricing/audit/Q-1"),
            r(HttpMethod.GET, "/api/v1/pricing/waterfall/Q-1"),
            r(HttpMethod.GET, "/api/v1/pricing/waterfall/Q-1/lines/0"),
            r(HttpMethod.GET, "/api/v1/pricing/contracted-prices/resolve"));

    /** Customer reads: commercial roles only. */
    private static final List<Route> CUSTOMER_READS = List.of(
            r(HttpMethod.GET, "/api/v1/pricing-customers"),
            r(HttpMethod.GET, "/api/v1/pricing-customers/1"));

    /** Rule and rule-set reads expose discount logic: approval tiers and Admin. */
    private static final List<Route> RULE_READS = List.of(
            r(HttpMethod.GET, "/api/v1/rules/1"),
            r(HttpMethod.GET, "/api/v1/rules/by-rule-set/1"),
            r(HttpMethod.GET, "/api/v1/rules/1/impact"),
            r(HttpMethod.GET, "/api/v1/rule-sets"),
            r(HttpMethod.GET, "/api/v1/rule-sets/1"));

    /** Administration writes: Admin only. */
    private static final List<Route> ADMIN_WRITES = List.of(
            r(HttpMethod.POST, "/api/v1/pricing-customers"),
            r(HttpMethod.PUT, "/api/v1/pricing-customers/1"),
            r(HttpMethod.DELETE, "/api/v1/pricing-customers/1"),
            r(HttpMethod.POST, "/api/v1/rules"),
            r(HttpMethod.PUT, "/api/v1/rules/1"),
            r(HttpMethod.DELETE, "/api/v1/rules/1"),
            r(HttpMethod.POST, "/api/v1/rules/1/validate"),
            r(HttpMethod.POST, "/api/v1/rule-sets"),
            r(HttpMethod.PUT, "/api/v1/rule-sets/1"),
            r(HttpMethod.DELETE, "/api/v1/rule-sets/1"),
            r(HttpMethod.POST, "/api/v1/rule-sets/1/activate"),
            r(HttpMethod.POST, "/api/v1/rule-sets/1/deprecate"),
            r(HttpMethod.POST, "/api/v1/pricing/currency-rates"),
            r(HttpMethod.POST, "/api/v1/pricing/guidance-bands"),
            r(HttpMethod.POST, "/api/v1/pricing/procedures"),
            r(HttpMethod.POST, "/api/v1/pricing/procedures/p/versions/1/release"));

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};
    private static final String[] APPROVAL_TIERS_AND_ADMIN = {"DealDesk", "SalesVP", "CFO", "Admin"};

    /** Not a stereotype, so component scanning elsewhere never picks it up. */
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, PricingRoleSecurityConfiguration.class})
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

    private int call(Route route, String bearer) throws Exception {
        var request = MockMvcRequestBuilders.request(route.method(), route.path());
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private void expect(List<Route> routes, String bearer, int expected, String who) throws Exception {
        for (Route route : routes) {
            assertEquals(expected, call(route, bearer), who + " on " + route);
        }
    }

    private static List<Route> all() {
        return Stream.of(EXECUTION, CUSTOMER_READS, RULE_READS, ADMIN_WRITES).flatMap(List::stream).toList();
    }

    @Test
    @DisplayName("anonymous is 401 on every route")
    void anonymous() throws Exception {
        expect(all(), null, 401, "anonymous");
    }

    @Test
    @DisplayName("a token with no app role is 403 on every route")
    void noRole() throws Exception {
        expect(all(), TestTokens.user("bob").bearer(), 403, "no role");
    }

    @Test
    @DisplayName("execution routes: every commercial role and a service token pass")
    void executionAllowed() throws Exception {
        for (String role : COMMERCIAL) {
            expect(EXECUTION, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(EXECUTION, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 200, "service");
    }

    @Test
    @DisplayName("customer reads: commercial roles pass; a service token does not")
    void customerReads() throws Exception {
        for (String role : COMMERCIAL) {
            expect(CUSTOMER_READS, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(CUSTOMER_READS, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
    }

    @Test
    @DisplayName("rule and rule-set reads: CPQ.User is refused, approval tiers and Admin pass")
    void ruleReads() throws Exception {
        expect(RULE_READS, TestTokens.user("bob", "CPQ.User").bearer(), 403, "CPQ.User");
        for (String role : APPROVAL_TIERS_AND_ADMIN) {
            expect(RULE_READS, TestTokens.user("bob", role).bearer(), 200, role);
        }
        expect(RULE_READS, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
    }

    @Test
    @DisplayName("administration writes: only Admin passes")
    void adminWrites() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            expect(ADMIN_WRITES, TestTokens.user("bob", role).bearer(), 403, role);
        }
        expect(ADMIN_WRITES, TestTokens.service("quote-service", "Internal.Invoke").bearer(), 403, "service");
        expect(ADMIN_WRITES, TestTokens.user("alice", "Admin").bearer(), 200, "Admin");
    }

    @Test
    @DisplayName("another tenant's token with no role is refused; tid never grants a role")
    void foreignTenantNoRole() throws Exception {
        String other = TestTokens.user("mallory").tenant("11111111-1111-4111-8111-111111111111").bearer();
        expect(all(), other, 403, "other tenant");
    }

    @Test
    @DisplayName("routes outside this change are unchanged: simulate and currency-rate reads need only authentication")
    void otherRoutesUnchanged() throws Exception {
        expect(List.of(r(HttpMethod.POST, "/api/v1/pricing/simulate"),
                        r(HttpMethod.GET, "/api/v1/pricing/currency-rates")),
                TestTokens.user("bob").bearer(), 200, "authenticated");
    }
}
