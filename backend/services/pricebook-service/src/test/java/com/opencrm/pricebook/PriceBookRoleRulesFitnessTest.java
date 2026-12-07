package com.opencrm.pricebook;

import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fitness test: every non-GET route of every public {@code /api/**} controller in this service, plus the cost
 * reads, is refused (403) for a CPQ.User token, an app token with no role and an internal-invoke token, and is
 * not refused for Admin. Routes are discovered from the controller annotations, so a new write route with no
 * explicit rule fails here. No controller beans are needed: the security chain answers before dispatch.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PriceBookRoleRulesFitnessTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class PriceBookRoleRulesFitnessTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.pricebook.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    static class App {
    }

    /** Read-only POSTs that must stay open to any authenticated caller. */
    private static final java.util.Set<String> READ_ONLY_POSTS = java.util.Set.of();

    record Route(HttpMethod method, String path) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static boolean guardedRead(String path) {
        return (path.startsWith("/api/v1/cost-books") || path.endsWith("/cost"));
    }

    private static List<Route> discover(boolean wantGuarded) throws Exception {
        List<Route> routes = new ArrayList<>();
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (BeanDefinition bd : scanner.findCandidateComponents("com.opencrm.pricebook")) {
            Class<?> type = Class.forName(bd.getBeanClassName());
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            List<String> prefixes = base == null || base.path().length == 0 ? List.of("") : List.of(base.path());
            for (Method m : type.getDeclaredMethods()) {
                RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (rm == null || rm.method().length == 0) {
                    continue;
                }
                List<String> subs = rm.path().length == 0 ? List.of("") : List.of(rm.path());
                for (String prefix : prefixes) {
                    if (!prefix.startsWith("/api/")) {
                        continue; // /internal/** is gated by the internal authority in libs/security
                    }
                    for (String sub : subs) {
                        String path = (prefix + sub).replaceAll("\\{[^}]+}", "1");
                        for (var rmMethod : rm.method()) {
                            HttpMethod method = HttpMethod.valueOf(rmMethod.name());
                            boolean write = method != HttpMethod.GET && !READ_ONLY_POSTS.contains(path);
                            boolean guarded = method == HttpMethod.GET && guardedRead(path);
                            boolean open = method == HttpMethod.GET && !guardedRead(path)
                                    || READ_ONLY_POSTS.contains(path);
                            if (wantGuarded ? (write || guarded) : open) {
                                routes.add(new Route(method, path));
                            }
                        }
                    }
                }
            }
        }
        return routes;
    }

    static List<Route> protectedRoutes() throws Exception {
        return discover(true);
    }

    static List<Route> openRoutes() throws Exception {
        return discover(false);
    }

    static Stream<Route> routes() throws Exception {
        return protectedRoutes().stream();
    }

    static Stream<Route> open() throws Exception {
        return openRoutes().stream();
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

    private int call(Route r, String bearer) throws Exception {
        var req = MockMvcRequestBuilders.request(r.method(), r.path()).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType("application/json").content("{}");
        return mvc.perform(req).andReturn().getResponse().getStatus();
    }

    @Test
    void discoversPriceBookAndCostBookRoutes() throws Exception {
        assertThat(protectedRoutes()).hasSizeGreaterThanOrEqualTo(20);
    }

    @ParameterizedTest(name = "{0}: CPQ.User is 403")
    @MethodSource("routes")
    void cpqUserIsRefused(Route r) throws Exception {
        assertThat(call(r, TestTokens.user("alice", "CPQ.User").bearer())).isEqualTo(403);
    }

    @ParameterizedTest(name = "{0}: roleless app token is 403")
    @MethodSource("routes")
    void rolelessIsRefused(Route r) throws Exception {
        assertThat(call(r, TestTokens.user("alice").bearer())).isEqualTo(403);
    }

    @ParameterizedTest(name = "{0}: internal-invoke service token is 403")
    @MethodSource("routes")
    void internalInvokeIsRefused(Route r) throws Exception {
        assertThat(call(r, TestTokens.service("pricing", "Internal.Invoke").bearer())).isEqualTo(403);
    }

    /** No controller beans are loaded, so a request that passes the chain ends at 404 (no handler). */
    @ParameterizedTest(name = "{0}: Admin passes the security chain")
    @MethodSource("routes")
    void adminPassesTheChain(Route r) throws Exception {
        assertThat(call(r, TestTokens.user("ada", "Admin").bearer())).isEqualTo(404);
    }

    @ParameterizedTest(name = "{0}: open read passes the chain for CPQ.User")
    @MethodSource("open")
    void openReadsStayOpen(Route r) throws Exception {
        assertThat(call(r, TestTokens.user("alice", "CPQ.User").bearer())).isEqualTo(404);
    }

    @ParameterizedTest(name = "{0}: HEAD and OPTIONS cannot bypass the cost read rule")
    @ValueSource(strings = {"/api/v1/cost-books", "/api/v1/cost-books/1", "/api/v1/cost-books/1/entries",
            "/api/v1/cost-books/1/cost", "/api/v1/price-books/1/cost"})
    void headAndOptionsOnCostReadsAreRefused(String path) throws Exception {
        for (HttpMethod method : new HttpMethod[]{HttpMethod.HEAD, HttpMethod.OPTIONS}) {
            assertThat(call(new Route(method, path), TestTokens.user("alice", "CPQ.User").bearer()))
                    .as(method + " " + path).isEqualTo(403);
        }
    }

    @Test
    void discoversOpenReads() throws Exception {
        assertThat(openRoutes()).isNotEmpty();
    }

}
