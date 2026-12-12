package com.opencrm.quote.approval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuotePoolPricing;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.security.OpenCrmActorAutoConfiguration;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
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
import org.springframework.http.HttpStatus;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-986: escalate over HTTP through the real security chain, scoped to the token's tenant. */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ApprovalEscalateTenantHttpTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-986: approval escalate is tenant scoped")
class ApprovalEscalateTenantHttpTest {

    private static final String PATH = "/api/v1/quotes/approvals/7/escalate";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, ApprovalController.class, GlobalExceptionHandler.class})
    static class App implements WebMvcConfigurer {
        @Bean QuotePoolPricing poolPricing() { return Mockito.mock(QuotePoolPricing.class); }
        @Bean QuoteRepository quoteRepository() { return Mockito.mock(QuoteRepository.class); }
        @Bean ApprovalRoutingClient approvalRoutingClient() { return Mockito.mock(ApprovalRoutingClient.class); }
        @Bean ApprovalRequestRepository approvalRequestRepository() {
            return Mockito.mock(ApprovalRequestRepository.class);
        }

        @Bean
        ApprovalService approvalService(ApprovalRequestRepository approvals, QuoteRepository quotes,
                                        ApprovalRoutingClient routing) {
            return new ApprovalService(approvals, quotes, routing, true, Mockito.mock(RampScheduleGuard.class));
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
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(quotes, routing);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private static Quote quote(String tenant) {
        Quote quote = Quote.builder().quoteNumber("Q-42").name("n").customerExternalId("c").build();
        quote.setId(42L);
        quote.setTenantId(tenant);
        quote.setVersion(3L);
        quote.setStatus(QuoteStatus.PENDING_APPROVAL);
        return quote;
    }

    private static RoutingApprovalDto row(String tier) {
        return RoutingApprovalDto.builder().id(7L).quoteId("42").status("PENDING").approvalTier(tier).build();
    }

    @Test
    @DisplayName("quote-service escalate: an approval of another tenant is 404, routing is not asked to escalate, quote not saved")
    void otherTenantIsNotFound() throws Exception {
        when(routing.getById(7L)).thenReturn(row("DEAL_DESK"));
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote(TestTokens.TENANT)));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, "tenant-b")).thenReturn(Optional.empty());
        when(routing.escalate(7L)).thenReturn(row("SALES_VP"));
        when(routing.escalate(7L, 3L)).thenReturn(row("SALES_VP"));

        mvc.perform(post(PATH).accept(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("desk-b", "DealDesk").tenant("tenant-b").bearer()))
                .andExpect(status().isNotFound());

        verify(routing, never()).escalate(any());
        verify(routing, never()).escalate(any(), any());
        verify(quotes, never()).save(any());
    }

    @Test
    @DisplayName("quote-service escalate: routing's 403 for a caller without an approver role reaches the caller, nothing saved")
    void noApproverRoleIsForbidden() throws Exception {
        when(routing.getById(7L)).thenThrow(new BusinessException(
                "Deciding a DEAL_DESK approval needs an approver role", HttpStatus.FORBIDDEN, "APPROVER_ROLE_REQUIRED"));
        mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep", "CPQ.User").bearer()))
                .andExpect(status().isForbidden());

        verify(routing, never()).escalate(any());
        verify(routing, never()).escalate(any(), any());
        verify(quotes, never()).save(any());
    }

    @Test
    @DisplayName("quote-service escalate: an approval of the caller's own tenant still escalates and the quote tier follows")
    void sameTenantEscalates() throws Exception {
        Quote own = quote(TestTokens.TENANT);
        when(routing.getById(7L)).thenReturn(row("DEAL_DESK"));
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(own));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, TestTokens.TENANT)).thenReturn(Optional.of(own));
        when(routing.escalate(7L, 3L)).thenReturn(row("SALES_VP"));

        mvc.perform(post(PATH).accept(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer()))
                .andExpect(status().isOk());

        verify(routing).escalate(7L, 3L);
        assertThat(own.getApprovalTier()).isEqualTo("SALES_VP");
    }

    @Test
    @DisplayName("quote-service escalate: another tenant's approval and an unknown approval id answer the same status and error code")
    void otherTenantMatchesUnknownId() throws Exception {
        when(routing.getById(7L)).thenReturn(row("DEAL_DESK"));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, "tenant-b")).thenReturn(Optional.empty());
        when(routing.getById(8L)).thenThrow(new ResourceNotFoundException("ApprovalRequest", 8L));
        String bearer = TestTokens.user("desk-b", "DealDesk").tenant("tenant-b").bearer();

        var foreign = mvc.perform(post(PATH).accept(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        var unknown = mvc.perform(post("/api/v1/quotes/approvals/8/escalate").accept(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();

        assertThat(errorCodeOf(foreign)).isEqualTo(errorCodeOf(unknown));
    }

    @Test
    @DisplayName("quote-service escalate: a token without a tenant is refused with 403 and nothing is escalated")
    void missingTenantIsForbidden() throws Exception {
        when(routing.getById(7L)).thenReturn(row("DEAL_DESK"));
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote(TestTokens.TENANT)));
        when(routing.escalate(7L)).thenReturn(row("SALES_VP"));
        when(routing.escalate(7L, 3L)).thenReturn(row("SALES_VP"));
        mvc.perform(post(PATH).accept(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-x", "DealDesk").tenant("").bearer()))
                .andExpect(status().isForbidden());

        verify(routing, never()).escalate(any());
        verify(routing, never()).escalate(any(), any());
        verify(quotes, never()).save(any());
    }

    private static String errorCodeOf(String body) throws Exception {
        return new ObjectMapper().readTree(body).path("errorCode").asText();
    }
}
