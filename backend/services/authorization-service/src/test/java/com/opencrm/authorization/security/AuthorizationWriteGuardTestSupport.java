package com.opencrm.authorization.security;

import com.opencrm.authorization.config.GlobalExceptionHandler;
import com.opencrm.authorization.controller.AuthorizationController;
import com.opencrm.authorization.service.AuthorizationQueryService;
import com.opencrm.authorization.service.PermissionGrantService;
import com.opencrm.authorization.service.RoleAssignmentService;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * DRG-965 harness: the real {@code libs/security} chain in {@code jwt} mode, the real {@link AuthorizationController}
 * (its three services are mocks, so a request that passes authorization reaches it and answers 2xx), signed test
 * tokens. Write routes are discovered from {@link RequestMappingHandlerMapping}, not listed by hand, so a new write
 * route that nobody guarded is exercised here too. Access control is by role and caller only: no account or owner
 * scoping.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AuthorizationWriteGuardTestSupport.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
abstract class AuthorizationWriteGuardTestSupport {

    /** An allowlisted administrator client id in the tests that configure one. */
    static final String ADMIN_CLIENT = "0a1b2c3d-0000-4000-8000-000000000001";
    /** A service identity that holds Internal.Invoke but is not an administrator. */
    static final String OTHER_CLIENT = "0a1b2c3d-0000-4000-8000-000000000002";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, AuthorizationController.class, GlobalExceptionHandler.class})
    @ComponentScan(basePackages = "com.opencrm.authorization.security")
    static class App {
    }

    @MockitoBean
    RoleAssignmentService roleAssignmentService;
    @MockitoBean
    PermissionGrantService permissionGrantService;
    @MockitoBean
    AuthorizationQueryService authorizationQueryService;

    record Route(HttpMethod method, String path, String body) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    @Autowired
    WebApplicationContext context;
    @Autowired
    RequestMappingHandlerMapping handlerMapping;

    MockMvc mvc;

    @BeforeEach
    void buildMockMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    /** Every non-GET route of the authorization controller, with a body that passes validation. */
    List<Route> writeRoutes() {
        List<Route> routes = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            if (entry.getValue().getBeanType() != AuthorizationController.class) {
                continue;
            }
            for (RequestMethod method : entry.getKey().getMethodsCondition().getMethods()) {
                if (method == RequestMethod.GET) {
                    continue;
                }
                for (String path : entry.getKey().getPathPatternsCondition().getPatternValues()) {
                    routes.add(new Route(HttpMethod.valueOf(method.name()), path, bodyFor(path)));
                }
            }
        }
        return routes;
    }

    private static String bodyFor(String path) {
        return path.endsWith("/permission-grants")
                ? "{\"roleName\":\"Sales\",\"action\":\"read\",\"resource\":\"quote\"}"
                : "{\"principalId\":\"user-1\",\"roleName\":\"Sales\"}";
    }

    int call(Route route, String bearer) throws Exception {
        var request = MockMvcRequestBuilders.request(route.method(), route.path())
                .contentType("application/json").content(route.body());
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    int authorize(String bearer) throws Exception {
        var request = MockMvcRequestBuilders.get("/internal/v1/authorization/authorize")
                .param("principalId", "user-1").param("action", "read").param("resource", "quote")
                .header(HttpHeaders.AUTHORIZATION, bearer);
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    static String service(String clientId) {
        return TestTokens.service(clientId, "Internal.Invoke").bearer();
    }
}
