package com.opencrm.quote.lineitem;

import com.opencrm.quote.comparison.ComparisonController;
import com.opencrm.quote.comparison.ComparisonService;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-962: line writes and mark-primary need a quote-editing role, like bulk remove. Reads keep the baseline. */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = QuoteWriteRoleGateTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class QuoteWriteRoleGateTest {

    private static final QuoteLineItemService LINES = mock(QuoteLineItemService.class);
    private static final ComparisonService COMPARISON = mock(ComparisonService.class);
    private static final String LINE_BODY = "{\"productExternalId\":\"sku\",\"quantity\":1,\"listPrice\":10}";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.quote.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        QuoteLineItemController lineController() {
            return new QuoteLineItemController(LINES);
        }

        @Bean
        ComparisonController comparisonController() {
            return new ComparisonController(COMPARISON);
        }
    }

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        reset(LINES, COMPARISON);
    }

    private static MockHttpServletRequestBuilder write(String route) {
        return switch (route) {
            case "ADD" -> post("/api/v1/quotes/9/line-items").contentType(MediaType.APPLICATION_JSON).content(LINE_BODY);
            case "UPDATE" -> put("/api/v1/quotes/9/line-items/5").contentType(MediaType.APPLICATION_JSON).content(LINE_BODY);
            case "REMOVE" -> delete("/api/v1/quotes/9/line-items/5");
            case "GROUP" -> post("/api/v1/quotes/9/line-items/group").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"lineItemIds\":[5],\"groupName\":\"g\",\"expectedQuoteVersion\":0}");
            default -> post("/api/v1/quotes/9/primary");
        };
    }

    @ParameterizedTest(name = "{0}: no token is 401")
    @ValueSource(strings = {"ADD", "UPDATE", "REMOVE", "GROUP", "PRIMARY"})
    void anonymousIsRefused(String route) throws Exception {
        mvc.perform(write(route)).andExpect(status().isUnauthorized());
        verifyNoInteractions(LINES, COMPARISON);
    }

    @ParameterizedTest(name = "{0} by {1} is 403")
    @CsvSource({
            "ADD,Admin", "UPDATE,Admin", "REMOVE,Admin", "GROUP,Admin", "PRIMARY,Admin",
            "ADD,NotARealRole", "UPDATE,InstalledBase.Read", "REMOVE,NotARealRole", "GROUP,InstalledBase.Read",
            "PRIMARY,InstalledBase.Read", "PRIMARY,NotARealRole"})
    void refusedRoleIs403(String route, String role) throws Exception {
        mvc.perform(write(route).header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", role).bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(LINES, COMPARISON);
    }

    @ParameterizedTest(name = "{0}: roleless and service tokens are 403")
    @ValueSource(strings = {"ADD", "UPDATE", "REMOVE", "GROUP", "PRIMARY"})
    void rolelessAndServiceTokensAreRefused(String route) throws Exception {
        mvc.perform(write(route).header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice").bearer()))
                .andExpect(status().isForbidden());
        mvc.perform(write(route).header(HttpHeaders.AUTHORIZATION,
                        TestTokens.service("quote-service", "Internal.Invoke").bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(LINES, COMPARISON);
    }

    @ParameterizedTest(name = "{0} by {1} is not refused")
    @CsvSource({"ADD,CPQ.User", "UPDATE,DealDesk", "ADD,CFO", "UPDATE,SalesVP", "REMOVE,CPQ.User", "REMOVE,DealDesk", "GROUP,SalesVP", "PRIMARY,CFO", "PRIMARY,CPQ.User"})
    void allowedRoleIsNotRefused(String route, String role) throws Exception {
        mvc.perform(write(route).header(HttpHeaders.AUTHORIZATION, TestTokens.user("editor", role).bearer()))
                .andExpect(status().is2xxSuccessful());
    }
}
