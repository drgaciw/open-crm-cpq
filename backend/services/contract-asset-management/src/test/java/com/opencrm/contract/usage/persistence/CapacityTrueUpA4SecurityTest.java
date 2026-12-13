package com.opencrm.contract.usage.persistence;

import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1034 / DRG-570 RBAC &amp; tenant isolation security test for {@link CapacityTrueUpA4Controller}.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CapacityTrueUpA4SecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-1034/570 true-up A4 API: Admin writes, commercial reads, JWT tid required")
class CapacityTrueUpA4SecurityTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String BASE = CapacityTrueUpA4Controller.BASE_PATH;

    @Configuration
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, CapacityTrueUpA4SecurityConfiguration.class})
    static class App {
        @Bean
        CapacityTrueUpA4Service service() {
            @SuppressWarnings("unchecked")
            ObjectProvider<CapacityTrueUpA4Repository> repoProvider = mock(ObjectProvider.class);
            when(repoProvider.getIfAvailable()).thenReturn(null);
            return new CapacityTrueUpA4Service(repoProvider);
        }

        @Bean
        CapacityTrueUpA4Controller controller(CapacityTrueUpA4Service service) {
            return new CapacityTrueUpA4Controller(service);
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
    @DisplayName("Anonymous is 401; no-role & commercial writes are 403; Admin write without tid is 403; commercial read reaches controller (404 missing)")
    void roleAndTenantIsolationEnforced() throws Exception {
        UUID snapId = UUID.randomUUID();
        UUID assessId = UUID.randomUUID();
        String body = "{\"entitlement\":100,\"currency\":\"USD\"}";

        mvc.perform(post(BASE + "/snapshots/" + snapId + "/assess")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());

        mvc.perform(post(BASE + "/snapshots/" + snapId + "/assess")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        mvc.perform(post(BASE + "/assessments/" + assessId + "/corrections")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk", "DealDesk").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());

        // Admin without valid tid -> 403 TENANT_REQUIRED
        mvc.perform(post(BASE + "/snapshots/" + snapId + "/assess")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin", "Admin").tenant("").bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/snapshots/" + snapId + "/assess")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin", "Admin").tenant("not-a-uuid").bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        // Admin with verified tid reaches controller -> 404 for unknown server snapshot
        mvc.perform(post(BASE + "/snapshots/" + snapId + "/assess")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin", "Admin").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());

        // Commercial role read reaches controller -> 404 for unknown assessment
        mvc.perform(get(BASE + "/assessments/" + assessId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").tenant(TENANT_A).bearer()))
                .andExpect(status().isNotFound());
    }
}
