package com.opencrm.configuration.config;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductOwnershipClient;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-985: a blank productId or bundleId counts as absent. It is saved as null and the configuration model is
 * compiled and cached under the subject that is actually set. The tenant checks from DRG-982/DRG-984 still apply.
 * Real security chain, real controller and service, signed tokens; the repository is a mock so the saved row can be
 * inspected, and the model compiler is a spy so the compiled subject can be inspected.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ConfigurationSessionBlankSubjectTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-985 configuration session create: blank subject ids")
class ConfigurationSessionBlankSubjectTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";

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
        ConfigurationModelCache configurationModelCache() {
            return new ConfigurationModelCache();
        }

        @Bean
        ConfigurationModelCompiler configurationModelCompiler() {
            return spy(new ConfigurationModelCompiler());
        }

        @Bean
        ConfigurationSessionService sessionService(ConfigurationSessionRepository repository,
                                                   OutboxEventPublisher outbox,
                                                   ProductOwnershipClient productOwnership,
                                                   ConfigurationModelCache cache,
                                                   ConfigurationModelCompiler compiler) {
            return new ConfigurationSessionService(repository, mock(ConstraintSolver.class),
                    outbox, cache,
                    compiler, mock(ConfigurationSessionMapper.class), productOwnership);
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
    @Autowired private ConfigurationModelCache cache;
    @Autowired private ConfigurationModelCompiler compiler;

    private MockMvc mvc;

    @BeforeEach
    void build() {
        reset(repository, outbox, productOwnership, compiler);
        cache.clear();
        when(repository.save(any(ConfigurationSession.class))).thenAnswer(call -> call.getArgument(0));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private String bearer() {
        return TestTokens.user("alice", "CPQ.User").tenant(TENANT_A).bearer();
    }

    private ConfigurationSession savedSession() {
        ArgumentCaptor<ConfigurationSession> saved = ArgumentCaptor.forClass(ConfigurationSession.class);
        verify(repository).save(saved.capture());
        return saved.getValue();
    }

    @Test
    @DisplayName("AC-1/AC-2: an empty productId with a bundle saves productId null and keys the model on the bundle")
    void emptyProductIdWithBundleIsSavedAsNullAndKeyedOnBundle() throws Exception {
        mvc.perform(post("/api/v1/configurations").param("productId", "").param("bundleId", "7")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isCreated());

        ConfigurationSession session = savedSession();
        assertThat(session.getProductId()).isNull();
        assertThat(session.getBundleId()).isEqualTo("7");
        verify(compiler).compile("7");
        verify(compiler, never()).compile("");
        verify(productOwnership).requireBundleVisibleToCaller("7");
        verify(productOwnership, never()).requireVisibleToCaller(any());
    }

    @Test
    @DisplayName("AC-1/AC-2: a whitespace productId with a bundle saves productId null and keys the model on the bundle")
    void whitespaceProductIdWithBundleIsSavedAsNullAndKeyedOnBundle() throws Exception {
        mvc.perform(post("/api/v1/configurations").param("productId", "   ").param("bundleId", "7")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isCreated());

        ConfigurationSession session = savedSession();
        assertThat(session.getProductId()).isNull();
        verify(compiler).compile("7");
        verify(compiler, never()).compile("   ");
    }

    @Test
    @DisplayName("AC-1: a blank bundleId with a product saves bundleId null and keys the model on the product")
    void blankBundleIdWithProductIsSavedAsNull() throws Exception {
        mvc.perform(post("/api/v1/configurations").param("productId", "10").param("bundleId", " ")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isCreated());

        ConfigurationSession session = savedSession();
        assertThat(session.getBundleId()).isNull();
        assertThat(session.getProductId()).isEqualTo("10");
        verify(compiler).compile("10");
        verify(productOwnership).requireVisibleToCaller("10");
    }

    @Test
    @DisplayName("AC-3: an empty productId with a bundle in another tenant is still 404 and nothing is saved")
    void emptyProductIdWithBundleInAnotherTenantIsNotFound() throws Exception {
        doThrow(new ResourceNotFoundException("Bundle", "7"))
                .when(productOwnership).requireBundleVisibleToCaller("7");

        mvc.perform(post("/api/v1/configurations").param("productId", "").param("bundleId", "7")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isNotFound());

        verify(repository, never()).save(any());
        verifyNoInteractions(outbox);
        verifyNoInteractions(compiler);
    }

    @Test
    @DisplayName("AC-3: a blank bundleId with a product in another tenant is still 404 and nothing is saved")
    void blankBundleIdWithProductInAnotherTenantIsNotFound() throws Exception {
        doThrow(new ResourceNotFoundException("Product", "10"))
                .when(productOwnership).requireVisibleToCaller("10");

        mvc.perform(post("/api/v1/configurations").param("productId", "10").param("bundleId", "")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isNotFound());

        verify(repository, never()).save(any());
        verifyNoInteractions(outbox);
    }
}
