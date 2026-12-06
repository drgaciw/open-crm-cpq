package com.opencrm.product;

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
 * Fitness test: every non-GET route of every public {@code /api/**} controller in this service, except the read-only
 * {@code POST /api/v1/configuration/validate}, is refused (403) for a CPQ.User token, an app token with no role and an internal-invoke token, and is
 * not refused for Admin. Routes are discovered from the controller annotations, so a new write route with no
 * explicit rule fails here. No controller beans are needed: the security chain answers before dispatch.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CatalogRoleRulesFitnessTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class CatalogRoleRulesFitnessTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.product.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    static class App {
    }

    record Route(HttpMethod method, String path) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    static List<Route> protectedRoutes() throws Exception {
        List<Route> routes = new ArrayList<>();
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (BeanDefinition bd : scanner.findCandidateComponents("com.opencrm.product")) {
            Class<?> type = Class.forName(bd.getBeanClassName());
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            String prefix = base == null || base.path().length == 0 ? "" : base.path()[0];
            if (!prefix.startsWith("/api/")) {
                continue; // /internal/** is gated by the internal authority in libs/security
            }
            for (Method m : type.getDeclaredMethods()) {
                RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (rm == null || rm.method().length == 0) {
                    continue;
                }
                String sub = rm.path().length == 0 ? "" : rm.path()[0];
                String path = (prefix + sub).replaceAll("\\{[^}]+}", "1");
                HttpMethod method = HttpMethod.valueOf(rm.method()[0].name());
                boolean readOnlyPost = path.equals("/api/v1/configuration/validate");
                if (method != HttpMethod.GET && !readOnlyPost) {
                    routes.add(new Route(method, path));
                }
            }
        }
        return routes;
    }

    static Stream<Route> routes() throws Exception {
        return protectedRoutes().stream();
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
    void discoversCatalogWriteRoutes() throws Exception {
        assertThat(protectedRoutes()).hasSizeGreaterThanOrEqualTo(25);
    }

    @Test
    void readOnlyValidateStaysOpenToCpqUser() throws Exception {
        var req = MockMvcRequestBuilders.post("/api/v1/configuration/validate")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "CPQ.User").bearer())
                .contentType("application/json").content("{}");
        assertThat(mvc.perform(req).andReturn().getResponse().getStatus()).isNotIn(401, 403);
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
        assertThat(call(r, TestTokens.service("configuration", "Internal.Invoke").bearer())).isEqualTo(403);
    }

    @ParameterizedTest(name = "{0}: Admin passes the security chain")
    @MethodSource("routes")
    void adminIsNotRefused(Route r) throws Exception {
        assertThat(call(r, TestTokens.user("ada", "Admin").bearer())).isNotIn(401, 403);
    }
}
