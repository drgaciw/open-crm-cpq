package com.opencrm.configuration.config;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.product.ProductOwnershipClient;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.session.ConfigurationSession;
import com.opencrm.configuration.session.ConfigurationSessionController;
import com.opencrm.configuration.session.ConfigurationSessionRepository;
import com.opencrm.configuration.session.ConfigurationSessionService;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-977 (DoD C17/P03): creating a session takes its tenant from the caller's signed token, the same source as the
 * other session routes, and refuses a caller with no tenant. Real security chain, real controller and service,
 * signed tokens; the repository is a mock so the saved row can be inspected.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ConfigurationSessionCreateTenantTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-977 configuration session create: caller tenant")
class ConfigurationSessionCreateTenantTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ConfigurationRoleSecurityConfiguration.class,
            GlobalExceptionHandler.class})
    static class App {
        @Bean
        ConfigurationSessionRepository sessionRepository() {
            return mock(ConfigurationSessionRepository.class);
        }

        @Bean
        OutboxEventPublisher outboxEventPublisher() {
            return mock(OutboxEventPublisher.class);
        }

        @Bean
        ProductOwnershipClient productOwnershipClient() {
            return mock(ProductOwnershipClient.class);
        }

        @Bean
        ConfigurationSessionService sessionService(ConfigurationSessionRepository repository,
                                                   OutboxEventPublisher outbox,
                                                   ProductOwnershipClient productOwnership) {
            return new ConfigurationSessionService(repository, mock(ConstraintSolver.class),
                    outbox, new ConfigurationModelCache(),
                    new ConfigurationModelCompiler(), mock(ConfigurationSessionMapper.class), productOwnership);
        }

        @Bean
        ConfigurationSessionController sessionController(ConfigurationSessionService service) {
            return new ConfigurationSessionController(service, new CurrentActor("service:configuration-engine", false));
        }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private ConfigurationSessionRepository repository;
    @Autowired private OutboxEventPublisher outbox;
    @Autowired private ProductOwnershipClient productOwnership;

    private MockMvc mvc;

    @BeforeEach
    void build() {
        reset(repository, outbox, productOwnership);
        when(repository.save(any(ConfigurationSession.class))).thenAnswer(call -> call.getArgument(0));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private MockHttpServletRequestBuilder create(String bearer) {
        return post("/api/v1/configurations").param("productId", "10").header(HttpHeaders.AUTHORIZATION, bearer);
    }

    @Test
    @DisplayName("a caller with no tenant is 403 CONFIGURATION_TENANT_REQUIRED and nothing is saved")
    void callerWithoutTenantIsRefused() throws Exception {
        mvc.perform(create(TestTokens.user("carol", "CPQ.User").tenant(" ").bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CONFIGURATION_TENANT_REQUIRED"));

        verify(repository, never()).save(any());
        verifyNoInteractions(outbox);
    }

    @Test
    @DisplayName("the session is recorded in the token's tenant, whatever the request carries")
    void sessionIsRecordedInTheTokenTenant() throws Exception {
        mvc.perform(create(TestTokens.user("alice", "CPQ.User").tenant(TENANT_A).bearer())
                        .param("tenantId", TENANT_B))
                .andExpect(status().isCreated());

        ArgumentCaptor<ConfigurationSession> saved = ArgumentCaptor.forClass(ConfigurationSession.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getTenantId()).isEqualTo(TENANT_A);
    }

    @Test
    @DisplayName("DRG-982: a product in another tenant is 404 and nothing is saved or published")
    void productInAnotherTenantIsNotFound() throws Exception {
        org.mockito.Mockito.doThrow(new ResourceNotFoundException("Product", "10"))
                .when(productOwnership).requireVisibleToCaller("10");

        mvc.perform(create(TestTokens.user("alice", "CPQ.User").tenant(TENANT_A).bearer()))
                .andExpect(status().isNotFound());

        verify(repository, never()).save(any());
        verifyNoInteractions(outbox);
    }

    @Test
    @DisplayName("DRG-982: a product in the caller's own tenant still creates the session")
    void productInOwnTenantStillCreates() throws Exception {
        mvc.perform(create(TestTokens.user("alice", "CPQ.User").tenant(TENANT_A).bearer()))
                .andExpect(status().isCreated());

        verify(productOwnership).requireVisibleToCaller("10");
        verify(repository).save(any(ConfigurationSession.class));
    }

    private MockHttpServletRequestBuilder createBundle(String bearer) {
        return post("/api/v1/configurations").param("bundleId", "7").header(HttpHeaders.AUTHORIZATION, bearer);
    }

    @Test
    @DisplayName("DRG-984: a bundle in another tenant is 404 and nothing is saved or published")
    void bundleInAnotherTenantIsNotFound() throws Exception {
        org.mockito.Mockito.doThrow(new ResourceNotFoundException("Bundle", "7"))
                .when(productOwnership).requireBundleVisibleToCaller("7");

        mvc.perform(createBundle(TestTokens.user("alice", "CPQ.User").tenant(TENANT_A).bearer()))
                .andExpect(status().isNotFound());

        verify(repository, never()).save(any());
        verifyNoInteractions(outbox);
    }

    @Test
    @DisplayName("DRG-984: a bundle in the caller's own tenant still creates the session")
    void bundleInOwnTenantStillCreates() throws Exception {
        mvc.perform(createBundle(TestTokens.user("alice", "CPQ.User").tenant(TENANT_A).bearer()))
                .andExpect(status().isCreated());

        verify(productOwnership).requireBundleVisibleToCaller("7");
        verify(productOwnership, never()).requireVisibleToCaller(any());
        verify(repository).save(any(ConfigurationSession.class));
    }

    @Test
    @DisplayName("DRG-984: a caller with no configuration role is 403 before any lookup")
    void callerWithoutRoleIsForbidden() throws Exception {
        mvc.perform(createBundle(TestTokens.user("mallory", "Some.OtherRole").tenant(TENANT_A).bearer()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(productOwnership);
        verify(repository, never()).save(any());
    }
}
