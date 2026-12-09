package com.opencrm.pricebook.internal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricebook.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-539 RS256 MockMvc RBAC tests for {@code POST /internal/v1/price-books/resolve-as-of}.
 *
 * <p>Runs the real ADR-016 security chain in {@code jwt} mode: {@code Internal.Invoke} service callers
 * pass (200), anonymous callers get 401, commercial/roleless callers get 403, and user tokens without
 * {@code Internal.Invoke} are refused by the baseline {@code /internal/**} chain.</p>
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = InternalPriceBookResolveAsOfSecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-539 POST /internal/v1/price-books/resolve-as-of security tests")
class InternalPriceBookResolveAsOfSecurityTest {

    private static final String PATH = "/internal/v1/price-books/resolve-as-of";
    private static final String BODY = """
            {"effectiveDate":"2026-11-01","productExternalId":"SKU-SAAS-PRO","currency":"USD"}
            """;

    private static final PriceBookInternalResolutionService BATCH_SERVICE =
            mock(PriceBookInternalResolutionService.class);
    private static final PriceBookAsOfResolutionService AS_OF_SERVICE =
            mock(PriceBookAsOfResolutionService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.pricebook.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, InternalPriceBookController.class})
    static class App {
        @Bean
        PriceBookInternalResolutionService priceBookInternalResolutionService() {
            return BATCH_SERVICE;
        }

        @Bean
        PriceBookAsOfResolutionService priceBookAsOfResolutionService() {
            return AS_OF_SERVICE;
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
        reset(BATCH_SERVICE, AS_OF_SERVICE);
        when(AS_OF_SERVICE.resolveAsOf(any())).thenReturn(new ResolveAsOfResponse(
                10L, "pb-10-v2", 101L, "SKU-SAAS-PRO", "USD", "EACH",
                LocalDate.of(2026, 11, 1), new BigDecimal("52.0000"), new BigDecimal("40.0000"),
                "NA", PriceBookAsOfResolutionService.ACTIVE_STATUS));
    }

    @Test
    @DisplayName("Internal.Invoke service token receives 200 and resolves as-of price")
    void internalInvokeIsServed() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.priceBookVersionId").value("pb-10-v2"))
                .andExpect(jsonPath("$.data.listPrice").value(52.0))
                .andExpect(jsonPath("$.data.region").value("NA"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        verify(AS_OF_SERVICE).resolveAsOf(new ResolveAsOfRequest(
                LocalDate.of(2026, 11, 1), "SKU-SAAS-PRO", "USD", null, null, null));
    }

    @Test
    @DisplayName("service token with Internal.Invoke + Admin also passes")
    void internalInvokeWithAdminIsServed() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke", "Admin").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.listPrice").value(52.0));
    }

    @Test
    @DisplayName("anonymous caller receives 401")
    void anonymousIs401() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        verify(AS_OF_SERVICE, never()).resolveAsOf(any());
    }

    @ParameterizedTest(name = "user token with role {0} receives 403 on /internal/**")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"})
    void userRolesWithoutInternalInvokeAre403(String role) throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", role).bearer()))
                .andExpect(status().isForbidden());
        verify(AS_OF_SERVICE, never()).resolveAsOf(any());
    }

    @Test
    @DisplayName("roleless token receives 403")
    void rolelessIs403() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob").bearer()))
                .andExpect(status().isForbidden());
        verify(AS_OF_SERVICE, never()).resolveAsOf(any());
    }

    @Test
    @DisplayName("service UNRESOLVED_BASIS maps to HTTP 422 with UNRESOLVED_BASIS errorCode")
    void unresolvedBasisReturns422() throws Exception {
        when(AS_OF_SERVICE.resolveAsOf(any())).thenThrow(new BusinessException(
                "No effective price book entry found",
                HttpStatus.UNPROCESSABLE_CONTENT,
                PriceBookAsOfResolutionService.UNRESOLVED_BASIS));

        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke").bearer()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(PriceBookAsOfResolutionService.UNRESOLVED_BASIS));
    }
}
