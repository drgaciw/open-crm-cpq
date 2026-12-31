package com.opencrm.quote.evidence;

import com.opencrm.quote.security.CommercialDecisionAuditAuthorization;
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

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-612 (Decision A3) RBAC &amp; tenant isolation security test for {@link CommercialDecisionAuditController}.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CommercialDecisionAuditSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.quote.commercial-decision-audit.enabled=true"
})
@DisplayName("DRG-612 commercial-decision audit API: governance writes, commercial reads, JWT tid required")
class CommercialDecisionAuditSecurityTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String BASE = CommercialDecisionAuditController.BASE_PATH;

    @Configuration
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, CommercialDecisionAuditAuthorization.class})
    static class App {
        @Bean
        CommercialDecisionAuditService service() {
            @SuppressWarnings("unchecked")
            ObjectProvider<CommercialDecisionAuditRepository> repoProvider = mock(ObjectProvider.class);
            when(repoProvider.getIfAvailable()).thenReturn(null);
            return new CommercialDecisionAuditService(repoProvider);
        }

        @Bean
        CommercialDecisionAuditController controller(CommercialDecisionAuditService service) {
            return new CommercialDecisionAuditController(service);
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
    @DisplayName("Anonymous 401; CPQ.User write 403; DealDesk write without tid 403; commercial read reaches controller (404 missing)")
    void roleAndTenantBoundariesEnforced() throws Exception {
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post(BASE)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());

        // DealDesk without tid -> 403 TENANT_REQUIRED
        mvc.perform(get(BASE + "/subjects/Q-1/revisions/1/trace")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk", "DealDesk").tenant("").bearer()))
                .andExpect(status().isForbidden());

        // Commercial read with valid tid reaches controller -> 404 for unknown subject
        mvc.perform(get(BASE + "/subjects/Q-1/revisions/1/trace")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").tenant(TENANT_A).bearer()))
                .andExpect(status().isNotFound());
    }
}
