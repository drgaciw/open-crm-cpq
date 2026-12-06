package com.opencrm.contract.signature;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.signature.acl.StubESignatureProviderAdapter;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-959 (CAM part). The stub provider webhook is a machine route: a user token cannot complete an envelope. */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@org.springframework.test.context.ActiveProfiles("test")
@ContextConfiguration(classes = SignatureWebhookSecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
class SignatureWebhookSecurityTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, SignatureEnvelopeWebhookController.class,
            SignatureWebhookSecurityConfiguration.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        SignatureCoordinationService coordinationService() {
            return Mockito.mock(SignatureCoordinationService.class);
        }

        @Bean
        SignatureEnvelopeRepository envelopeRepository() {
            return Mockito.mock(SignatureEnvelopeRepository.class);
        }

        @Bean
        StubESignatureProviderAdapter stubAdapter() {
            return new StubESignatureProviderAdapter();
        }
    }

    private static final String ENVELOPE = "11111111-1111-4111-8111-111111111111";
    private static final String PATH = "/api/v1/signature-envelopes/" + ENVELOPE + "/webhooks/stub-provider";
    private static final String BODY = "{\"deliveryId\":\"d-1\",\"status\":\"COMPLETED\",\"signers\":[]}";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private SignatureCoordinationService coordination;
    @Autowired
    private SignatureEnvelopeRepository repository;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(coordination, repository);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private MockHttpServletRequestBuilder hook() {
        return post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY);
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(hook()).andExpect(status().isUnauthorized());
        verifyNoInteractions(coordination, repository);
    }

    @Test
    void aTokenSignedByAnotherKeyIsUnauthorized() throws Exception {
        mvc.perform(hook().header(HttpHeaders.AUTHORIZATION,
                        TestTokens.service("signature-provider", "Internal.Invoke").signedByForeignKey().bearer()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(coordination, repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CPQ.User", "SalesVP", "DealDesk", "CFO", "Legal", "Admin", "InstalledBase.Read", ""})
    void aUserTokenWithoutTheInternalRoleCannotCompleteAnEnvelope(String role) throws Exception {
        String[] roles = role.isEmpty() ? new String[0] : new String[] {role};
        mvc.perform(hook().header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", roles).bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(coordination, repository);
    }

    @Test
    void aServiceTokenWithoutTheInternalRoleIsForbidden() throws Exception {
        mvc.perform(hook().header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Admin").bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(coordination, repository);
    }

    @Test
    void aServiceTokenWithTheInternalRoleIsAccepted() throws Exception {
        SignatureEnvelope envelope = new SignatureEnvelope();
        envelope.setProviderEnvelopeRef("stub-env-1");
        when(repository.findByUuid(ENVELOPE)).thenReturn(Optional.of(envelope));

        mvc.perform(hook().header(HttpHeaders.AUTHORIZATION,
                        TestTokens.service("signature-provider", "Internal.Invoke").bearer()))
                .andExpect(status().isNoContent());
        verify(coordination).handleProviderWebhook(any(), any());
    }

    @Test
    void anUnknownEnvelopeIsNotFoundForAnAuthorisedCaller() throws Exception {
        when(repository.findByUuid(ENVELOPE)).thenReturn(Optional.empty());

        mvc.perform(hook().header(HttpHeaders.AUTHORIZATION,
                        TestTokens.service("signature-provider", "Internal.Invoke").bearer()))
                .andExpect(status().isNotFound());
        verifyNoInteractions(coordination);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/signature-envelopes/" + ENVELOPE + "/webhooks/stub-provider/",
            "/api/v1//signature-envelopes/" + ENVELOPE + "/webhooks/stub-provider",
            "/api/v1/signature-envelopes/" + ENVELOPE + "/webhooks//stub-provider",
            "/api/v1/signature-envelopes/" + ENVELOPE + "/Webhooks/stub-provider",
            "/api/v1/signature-envelopes/" + ENVELOPE + "/webhooks/stub-provider/x"})
    /** Case variant matches no route; the 500 is this test slice's catch-all handler, not a success. */
    void pathVariantsOfTheWebhookAreRefusedForAUserToken(String path) throws Exception {
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", "Admin", "CPQ.User").bearer()))
                .andExpect(result -> {
                    int code = result.getResponse().getStatus();
                    if (path.contains("/Webhooks/")) {
                        // Matches no route; the exact status here is the test slice's handler, so only "not 2xx".
                        assertThat(code / 100).isNotEqualTo(2);
                    } else {
                        assertThat(code).isEqualTo(403);
                    }
                });
        verifyNoInteractions(coordination, repository);
    }

    @Test
    void theWebhookBeanExistsOnlyInLocalAndTestProfiles() {
        for (String profile : new String[] {"dev", "test"}) {
            assertThat(controllerBeans(profile)).as(profile).isEqualTo(1);
        }
        for (String profile : new String[] {"prod", "staging", "default"}) {
            assertThat(controllerBeans(profile)).as(profile).isZero();
        }
    }

    private static int controllerBeans(String profile) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.setEnvironment(new MockEnvironment());
            if (!"default".equals(profile)) {
                ctx.getEnvironment().setActiveProfiles(profile);
            }
            ctx.register(SignatureEnvelopeWebhookController.class);
            ctx.registerBean(SignatureCoordinationService.class, () -> Mockito.mock(SignatureCoordinationService.class));
            ctx.registerBean(SignatureEnvelopeRepository.class, () -> Mockito.mock(SignatureEnvelopeRepository.class));
            ctx.registerBean(StubESignatureProviderAdapter.class, StubESignatureProviderAdapter::new);
            ctx.refresh();
            return ctx.getBeansOfType(SignatureEnvelopeWebhookController.class).size();
        }
    }
}
