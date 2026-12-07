package com.opencrm.security.web;

import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = LocalDevelopmentIdentityTest.App.class)
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "opencrm.env=local",
        "server.address=127.0.0.1",
        "opencrm.security.local-development.enabled=true",
        "opencrm.security.local-development.tenant-id=11111111-1111-4111-8111-111111111111"
})
class LocalDevelopmentIdentityTest {
    private static final String TENANT = "11111111-1111-4111-8111-111111111111";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(Probe.class)
    static class App {
    }

    @RestController
    static class Probe {
        @GetMapping("/api/v1/local-identity")
        String identity() {
            UserContext user = SecurityUtils.getCurrentUser().orElseThrow();
            return user.getTenantId() + ":" + user.getRoles().contains("ROLE_INSTALLED_BASE_READ");
        }
    }

    @Autowired
    WebApplicationContext context;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void securityChainSuppliesTenantAndInstalledBaseRole() throws Exception {
        MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build().perform(get("/api/v1/local-identity"))
                .andExpect(status().isOk())
                .andExpect(content().string(TENANT + ":true"));
    }

    @Test
    void internalRequestsDoNotGetTheLocalHumanIdentity() throws Exception {
        var identity = LocalDevelopmentIdentity.create(properties(), environment()).orElseThrow();
        var request = new MockHttpServletRequest("GET", "/internal/v1/test");
        request.setRemoteAddr("127.0.0.1");
        var response = new MockHttpServletResponse();
        AtomicReference<Boolean> hasCaller = new AtomicReference<>();
        identity.doFilter(request, response, (req, res) -> hasCaller.set(SecurityUtils.getCurrentCaller().isPresent()));
        assertThat(hasCaller.get()).isFalse();
    }

    @Test
    void localUserHasNoInternalServiceAuthority() throws Exception {
        var identity = LocalDevelopmentIdentity.create(properties(), environment()).orElseThrow();
        var request = new MockHttpServletRequest("GET", "/api/v1/assets");
        request.setRemoteAddr("127.0.0.1");
        AtomicReference<UserContext> caller = new AtomicReference<>();
        identity.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> caller.set(SecurityUtils.getCurrentUser().orElseThrow()));
        assertThat(caller.get().getTenantId()).isEqualTo(TENANT);
        assertThat(caller.get().getRoles()).contains("ROLE_INSTALLED_BASE_READ", "ROLE_CPQ_USER", "ROLE_CFO")
                .doesNotContain("ROLE_INTERNAL_INVOKE");
    }

    @Test
    void bearerRequestsDoNotBecomeLocalUsers() throws Exception {
        var identity = LocalDevelopmentIdentity.create(properties(), environment()).orElseThrow();
        var request = new MockHttpServletRequest("GET", "/api/v1/assets");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Authorization", "Bearer service-token");
        AtomicReference<Boolean> hasCaller = new AtomicReference<>();
        identity.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> hasCaller.set(SecurityUtils.getCurrentCaller().isPresent()));
        assertThat(hasCaller.get()).isFalse();
    }

    @Test
    void nonLoopbackRequestsAreRefused() throws Exception {
        var identity = LocalDevelopmentIdentity.create(properties(), environment()).orElseThrow();
        var request = new MockHttpServletRequest("GET", "/api/v1/assets");
        request.setRemoteAddr("192.0.2.1");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        identity.doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void requiresAnExplicitLocalProfileLoopbackAndTenant() {
        var properties = properties();
        var environment = environment();
        environment.setProperty("server.address", "0.0.0.0");
        assertThatThrownBy(() -> LocalDevelopmentIdentity.create(properties, environment))
                .isInstanceOf(IllegalStateException.class);
        environment.setProperty("server.address", "127.0.0.1");
        environment.setProperty("opencrm.env", "prod");
        assertThatThrownBy(() -> LocalDevelopmentIdentity.create(properties, environment))
                .isInstanceOf(IllegalStateException.class);
        environment.setProperty("opencrm.env", "local");
        environment.setActiveProfiles("test");
        assertThatThrownBy(() -> LocalDevelopmentIdentity.create(properties, environment))
                .isInstanceOf(IllegalStateException.class);
        environment.setActiveProfiles("dev");
        properties.getLocalDevelopment().setTenantId("1-1-1-1-1");
        assertThatThrownBy(() -> LocalDevelopmentIdentity.create(properties, environment))
                .isInstanceOf(IllegalStateException.class);
        properties.getLocalDevelopment().setTenantId(TENANT);
        properties.setMode(OpenCrmSecurityProperties.SecurityMode.JWT);
        assertThatThrownBy(() -> LocalDevelopmentIdentity.create(properties, environment))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void disabledByDefault() {
        assertThat(LocalDevelopmentIdentity.create(new OpenCrmSecurityProperties(), new MockEnvironment())).isEmpty();
    }

    private static OpenCrmSecurityProperties properties() {
        var properties = new OpenCrmSecurityProperties();
        properties.getLocalDevelopment().setEnabled(true);
        properties.getLocalDevelopment().setTenantId(TENANT);
        return properties;
    }

    private static MockEnvironment environment() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        environment.setProperty("opencrm.env", "local");
        environment.setProperty("server.address", "127.0.0.1");
        return environment;
    }
}
