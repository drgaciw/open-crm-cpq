package com.opencrm.quote.approval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.jev.JevClient;
import com.opencrm.jev.advisory.JevAdvisoryRunner;
import com.opencrm.jev.shadow.JevDecisionLogStore;
import com.opencrm.quote.approval.suggestion.ApprovalTierSuggestionController;
import com.opencrm.quote.approval.suggestion.ApprovalTierSuggestionService;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.OpenCrmActorAutoConfiguration;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-962: policy exception and tier suggestion over HTTP, for another tenant's and an untenanted quote. */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = QuotePolicyRoutesHttpScopeTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("Policy exception and tier suggestion routes answer for the caller's tenant only (DRG-962)")
class QuotePolicyRoutesHttpScopeTest {

    private static final String BODY = "{\"policyId\":7,\"quoteVersion\":3,\"justification\":\"one-off\","
            + "\"expiresAt\":\"2099-01-01T00:00:00Z\"}";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, QuotePolicyExceptionController.class,
            ApprovalTierSuggestionController.class, GlobalExceptionHandler.class})
    static class App implements WebMvcConfigurer {
        @Bean QuoteRepository quoteRepository() { return Mockito.mock(QuoteRepository.class); }
        @Bean ApprovalRoutingClient approvalRoutingClient() { return Mockito.mock(ApprovalRoutingClient.class); }
        @Bean JevDecisionLogStore decisionLog() { return Mockito.mock(JevDecisionLogStore.class); }

        @Bean
        QuotePolicyExceptionService exceptionService(QuoteRepository quotes, ApprovalRoutingClient routing) {
            return new QuotePolicyExceptionService(quotes, routing);
        }

        @Bean
        ApprovalTierSuggestionService suggestionService(QuoteRepository quotes, JevDecisionLogStore log) {
            JevClient jev = Mockito.mock(JevClient.class);
            when(jev.active(any())).thenReturn(true);
            return new ApprovalTierSuggestionService(quotes, jev, Mockito.mock(JevAdvisoryRunner.class), log, true);
        }

        @Override
        public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
            converters.add(0, new MappingJackson2HttpMessageConverter(
                    new ObjectMapper().registerModule(new JavaTimeModule())));
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired QuoteRepository quotes;
    @Autowired ApprovalRoutingClient routing;
    @Autowired JevDecisionLogStore log;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(quotes, routing, log);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private static Quote quote(String tenant) {
        Quote quote = Quote.builder().quoteNumber("Q-42").name("n").customerExternalId("c").build();
        quote.setId(42L);
        quote.setTenantId(tenant);
        quote.setVersion(3L);
        return quote;
    }

    /** The caller's own tenant lookup finds nothing; the unscoped lookup would find the quote. */
    private void hidden(String quoteTenant) {
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote(quoteTenant)));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("policy exception: another tenant's and an untenanted quote are 404 and nothing is recorded")
    void exceptionIsScoped() throws Exception {
        for (String tenant : new String[]{"11111111-1111-4111-8111-111111111111", null}) {
            hidden(tenant);
            mvc.perform(post("/api/v1/quotes/42/policy-exceptions").contentType(MediaType.APPLICATION_JSON)
                            .content(BODY)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk", "DealDesk").bearer()))
                    .andExpect(status().isNotFound());
        }
        verify(routing, never()).recordPolicyException(any());
    }

    @Test
    @DisplayName("tier suggestion: another tenant's and an untenanted quote read as unavailable, nothing is evaluated")
    void suggestionIsScoped() throws Exception {
        for (String tenant : new String[]{"11111111-1111-4111-8111-111111111111", null}) {
            hidden(tenant);
            mvc.perform(get("/api/v1/quotes/42/approvals/tier-suggestion")
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("seller", "CPQ.User").bearer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("UNAVAILABLE"));
        }
        verifyNoInteractions(log);
    }
}
