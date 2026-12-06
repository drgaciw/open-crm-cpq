package com.opencrm.contract.signature;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.signature.acl.ESignatureProviderAdapter;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-959 (AC-3): role rules and tenant scoping together, over HTTP through the real {@code libs/security} chain, the
 * real controller and the real coordination service (repository and provider mocked). A role-allowed caller of another
 * tenant is 404, a role-refused caller is 403 before any lookup, a token without a tenant is 403 TENANT_REQUIRED.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = SignatureEnvelopeChainScopeTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
class SignatureEnvelopeChainScopeTest {

    private static final SignatureEnvelopeRepository REPOSITORY = Mockito.mock(SignatureEnvelopeRepository.class);
    private static final ESignatureProviderAdapter PROVIDER = Mockito.mock(ESignatureProviderAdapter.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, SignatureEnvelopeController.class, SignatureCoordinationService.class,
            SignatureEnvelopeRoleConfiguration.class, GlobalExceptionHandler.class})
    static class App {
        @Bean SignatureEnvelopeRepository envelopeRepository() { return REPOSITORY; }
        @Bean SignatureEnvelopeEventRepository eventRepository() { return Mockito.mock(SignatureEnvelopeEventRepository.class); }
        @Bean ESignatureProviderAdapter provider() { return PROVIDER; }
        @Bean SignatureEventPublisher publisher() { return Mockito.mock(SignatureEventPublisher.class); }
        @Bean SignatureEnvelopeMapper mapper() { return Mockito.mock(SignatureEnvelopeMapper.class); }
    }

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final String ENVELOPE = UUID.randomUUID().toString();
    private static final String PATH = "/api/v1/signature-envelopes/" + ENVELOPE;

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        Mockito.reset(REPOSITORY, PROVIDER);
        SignatureEnvelope envelope = SignatureEnvelope.builder().aggregateType("ContractDocument").aggregateId("doc-1")
                .status(SignatureEnvelopeStatus.SENT).providerEnvelopeRef("stub-1").tenantId(TENANT_A).build();
        envelope.setUuid(ENVELOPE);
        when(REPOSITORY.findByUuid(ENVELOPE)).thenReturn(Optional.of(envelope));
        when(REPOSITORY.save(any(SignatureEnvelope.class))).thenAnswer(call -> call.getArgument(0));
    }

    private MockHttpServletRequestBuilder voidRequest(String bearer) {
        return MockMvcRequestBuilders.post(PATH + "/void").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"x\"}").header(HttpHeaders.AUTHORIZATION, bearer);
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    void aRoleAllowedCallerOfAnotherTenantIsNotFoundAndNothingReachesTheProvider() throws Exception {
        String other = TestTokens.user("caller", "Admin").tenant(TENANT_B.toString()).bearer();

        assertThat(status(MockMvcRequestBuilders.get(PATH).header(HttpHeaders.AUTHORIZATION, other))).isEqualTo(404);
        assertThat(status(voidRequest(other))).isEqualTo(404);
        verifyNoInteractions(PROVIDER);
        verify(REPOSITORY, never()).save(any());
    }

    @Test
    void aRefusedRoleOfTheOwnTenantIsForbiddenBeforeAnyLookup() throws Exception {
        String bearer = TestTokens.user("caller", "CPQ.User").tenant(TENANT_A.toString()).bearer();

        assertThat(status(voidRequest(bearer))).isEqualTo(403);
        verifyNoInteractions(REPOSITORY, PROVIDER);
    }

    @Test
    void aTokenWithoutATenantIsForbidden() throws Exception {
        String bearer = TestTokens.user("caller", "Admin").tenant("").bearer();

        var response = mvc.perform(MockMvcRequestBuilders.get(PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("TENANT_REQUIRED");
        verifyNoInteractions(REPOSITORY, PROVIDER);
    }

    @Test
    void theOwnTenantWithAnAllowedRoleVoidsTheEnvelope() throws Exception {
        String bearer = TestTokens.user("caller", "DealDesk").tenant(TENANT_A.toString()).bearer();

        assertThat(status(voidRequest(bearer))).isEqualTo(200);
        verify(PROVIDER).voidEnvelope(any(), any());
    }
}
