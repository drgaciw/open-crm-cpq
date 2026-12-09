package com.opencrm.approval.amendment;

import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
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

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1036 fail-closed security test: with ONLY {@code opencrm.approvals.submitters.client-ids} configured
 * and default empty {@code opencrm.approvals.deciders.client-ids}, even an allowlisted submitter service
 * ({@code quote-service}) receives HTTP 403 on approve, reject, and quote-get.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentApprovalDeciderFailClosedSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.approvals.submitters.client-ids=quote-service"
})
@DisplayName("DRG-1036 empty ApprovalDeciders allowlist fails closed (403) even when ApprovalSubmitters is populated")
class AmendmentApprovalDeciderFailClosedSecurityTest {

    private static final String BASE = AmendmentApprovalController.PATH;
    private static final String EVALUATE_BODY = """
            {
              "quoteId": "Q-500",
              "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
              "actingUserId": "oid-seller",
              "overrideTriggered": true
            }
            """;
    private static final String SUPERSEDE_BODY = """
            {
              "quoteId": "Q-500",
              "quoteTenantId": "00000000-0000-4000-8000-00000000c0de",
              "newRevisionRef": "rev-2"
            }
            """;

    private static final AmendmentApprovalService SERVICE = mock(AmendmentApprovalService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, AmendmentApprovalController.class})
    @ComponentScan(basePackages = "com.opencrm.approval", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean
        AmendmentApprovalService amendmentApprovalService() {
            return SERVICE;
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
        reset(SERVICE);
        when(SERVICE.evaluateAndSubmit(any())).thenReturn(new EvaluateAndSubmitResponse(
                true, "APR-10", 10L, "SALES_VP", ApprovalStatus.PENDING, List.of("OVERRIDE"), 0));
        when(SERVICE.supersedePendingOnRevision(any(AmendmentApprovalDtos.SupersedePendingRequest.class)))
                .thenReturn(new SupersedePendingResponse("Q-500", "rev-2", 1, List.of(10L)));
    }

    @Test
    @DisplayName("default empty decider allowlist denies quote-service on approve, reject, and quote-get while submitter routes stay open")
    void emptyDecidersFailClosedWhileSubmittersPass() throws Exception {
        String quoteService = TestTokens.service("quote-service", "Internal.Invoke").bearer();

        // Submitter routes pass because quote-service is on opencrm.approvals.submitters.client-ids
        mvc.perform(post(BASE + "/evaluate-and-submit").header(HttpHeaders.AUTHORIZATION, quoteService)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isOk());
        mvc.perform(post(BASE + "/supersede-pending").header(HttpHeaders.AUTHORIZATION, quoteService)
                        .contentType(MediaType.APPLICATION_JSON).content(SUPERSEDE_BODY))
                .andExpect(status().isOk());

        // Decider & quote-get routes fail closed (403) because opencrm.approvals.deciders.client-ids is empty
        mvc.perform(post(BASE + "/10/approve").header(HttpHeaders.AUTHORIZATION, quoteService))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/10/reject?reason=no").header(HttpHeaders.AUTHORIZATION, quoteService))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/quote/Q-500").header(HttpHeaders.AUTHORIZATION, quoteService))
                .andExpect(status().isForbidden());

        verify(SERVICE, never()).approve(any(), any(), any());
        verify(SERVICE, never()).reject(any(), any(), any(), any());
        verify(SERVICE, never()).listByQuoteId(any());
    }
}
