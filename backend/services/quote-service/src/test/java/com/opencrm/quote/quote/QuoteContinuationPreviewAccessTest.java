package com.opencrm.quote.quote;

import com.opencrm.quote.config.GlobalExceptionHandler;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-987: who may call {@code POST /api/v1/quotes/continuations/preview}, through the real security chain with the
 * service mocked. The route takes a subscription number, not a quote id, so there is no quote to hide for another
 * tenant. The chain adds no role rule for it today: it needs a valid token and nothing else. The owner has not
 * decided which roles may call it (DRG-987 AC-3); the last test records the current behaviour so a later role gate
 * turns it red on purpose.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = QuoteContinuationPreviewAccessTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("continuations/preview access (DRG-987)")
class QuoteContinuationPreviewAccessTest {

    private static final String PREVIEW = "/api/v1/quotes/continuations/preview";
    private static final String BODY = "{\"operation\":\"RENEWAL\",\"targetSubscriptionNumber\":\"SUB-1\","
            + "\"sourceSubscriptionLineUuid\":\"line-1\",\"observedRevision\":1,\"customerExternalId\":\"c-1\","
            + "\"currency\":\"USD\",\"quantity\":1}";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, QuoteContinuationController.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        QuoteContinuationService continuationService() {
            return Mockito.mock(QuoteContinuationService.class);
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired QuoteContinuationService continuations;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(continuations);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @Test
    @DisplayName("no token is 401 and the service is never reached")
    void noTokenIsUnauthorized() throws Exception {
        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());

        verify(continuations, never()).preview(any());
    }

    @Test
    @DisplayName("a token signed by a foreign key is 401 and the service is never reached")
    void foreignSignedTokenIsUnauthorized() throws Exception {
        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("seller", "CPQ.User").signedByForeignKey().bearer()))
                .andExpect(status().isUnauthorized());

        verify(continuations, never()).preview(any());
    }

    @Test
    @DisplayName("a seller token reaches the service")
    void sellerReachesTheService() throws Exception {
        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("seller", "CPQ.User").bearer()))
                .andExpect(status().isOk());

        verify(continuations).preview(any());
    }

    @Test
    @DisplayName("current behaviour, pending an owner decision: a token with no role is not refused by the chain")
    void noRoleTokenIsNotRefusedToday() throws Exception {
        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("nobody").bearer()))
                .andExpect(status().isOk());

        verify(continuations).preview(any());
    }
}
