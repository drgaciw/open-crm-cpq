package com.opencrm.pricebook.internal;

import com.opencrm.pricebook.config.GlobalExceptionHandler;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Route-level proof for {@code POST /internal/v1/price-books/resolve-batch} through the real security chain
 * and signed test tokens. The route needs the {@code Internal.Invoke} service role; anonymous callers get 401,
 * user tokens with CPQ.User, DealDesk, SalesVP, CFO, Admin or an unknown role (or no roles) are 403. Today the route derives no tenant: its result does not depend on any
 * tenant claim, and the controller hands only the region and product ids to the resolution service. This test
 * pins that current behaviour.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = InternalPriceBookResolveBatchSecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class InternalPriceBookResolveBatchSecurityTest {

    private static final String PATH = "/internal/v1/price-books/resolve-batch";
    private static final String BODY = """
            {"region":"EMEA","productExternalIds":["SKU-1","SKU-2"]}
            """;
    private static final String OTHER_TENANT = "00000000-0000-4000-8000-0000000000aa";

    private static final PriceBookInternalResolutionService RESOLUTION =
            mock(PriceBookInternalResolutionService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.pricebook.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, InternalPriceBookController.class})
    static class App {
        @Bean
        PriceBookInternalResolutionService priceBookInternalResolutionService() {
            return RESOLUTION;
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
        reset(RESOLUTION);
        when(RESOLUTION.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(42L)
                .priceBookCurrency("EUR")
                .entries(Map.of("SKU-1", ProductEntryResolveDto.builder()
                        .entryMatched(true)
                        .listPrice(new BigDecimal("100.00"))
                        .floorPrice(new BigDecimal("80.00"))
                        .currency("EUR")
                        .build()))
                .build());
    }

    @Test
    void serviceCallerWithInternalInvokeIsServed() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.priceBookId").value(42))
                .andExpect(jsonPath("$.data.entries['SKU-1'].entryMatched").value(true));
        verify(RESOLUTION).resolveBatch("EMEA", List.of("SKU-1", "SKU-2"));
    }

    @Test
    void anonymousCallerIs401() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        verify(RESOLUTION, never()).resolveBatch(any(), any());
    }

    @ParameterizedTest(name = "user token with role {0} is 403")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin", "NotARealRole"})
    void userTokenIs403(String role) throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", role).bearer()))
                .andExpect(status().isForbidden());
        verify(RESOLUTION, never()).resolveBatch(any(), any());
    }

    @Test
    void rolelessUserTokenIs403() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice").bearer()))
                .andExpect(status().isForbidden());
        verify(RESOLUTION, never()).resolveBatch(any(), any());
    }

    @Test
    void serviceCallerWithoutInternalInvokeIs403() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("pricing-service", "Admin").bearer()))
                .andExpect(status().isForbidden());
        verify(RESOLUTION, never()).resolveBatch(any(), any());
    }

    @Test
    void tokenSignedByAnotherKeyIs401() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke")
                                        .signedByForeignKey().bearer()))
                .andExpect(status().isUnauthorized());
        verify(RESOLUTION, never()).resolveBatch(any(), any());
    }

    /** Current behaviour: the route derives no tenant, so a different tenant claim changes nothing. */
    @Test
    void tenantClaimDoesNotChangeTheResolutionInput() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke").bearer()))
                .andExpect(status().isOk());
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke")
                                        .tenant(OTHER_TENANT).bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.priceBookId").value(42));
        verify(RESOLUTION, times(2)).resolveBatch("EMEA", List.of("SKU-1", "SKU-2"));
    }

    @Test
    void missingProductIdsIsRejectedBeforeResolution() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"region\":\"EMEA\"}")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.service("pricing-service", "Internal.Invoke").bearer()))
                .andExpect(status().is4xxClientError());
        verify(RESOLUTION, never()).resolveBatch(any(), any());
    }
}
