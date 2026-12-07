package com.opencrm.contract.renewal;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.junit.jupiter.api.extension.ExtendWith;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-462 / BC-07-05 fail-closed security tests: {@code Admin} role required, verified JWT {@code tid} -> 403
 * {@code TENANT_REQUIRED}, anonymous -> 401, cross-tenant -> 404.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = RenewalOpportunitySecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
class RenewalOpportunitySecurityTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, RenewalOpportunityController.class,
            RenewalOpportunitySecurityConfiguration.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        RenewalOpportunityService renewalOpportunityService() {
            return Mockito.mock(RenewalOpportunityService.class);
        }
    }

    private static final UUID CONTRACT = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private RenewalOpportunityService service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private static List<MockHttpServletRequestBuilder> allRoutes() {
        return List.of(
                get("/api/v1/contracts/renewal-candidates")
                        .param("windowStart", "2026-12-01")
                        .param("windowEnd", "2026-12-31"),
                post("/api/v1/contracts/" + CONTRACT + "/renewal-opportunity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"renewalTermMonths\":12}"));
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        for (MockHttpServletRequestBuilder route : allRoutes()) {
            mvc.perform(route).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
    }

    @Test
    void signedTokenWithBlankOrNonGuidTidIsForbidden() throws Exception {
        for (String tid : new String[] {"", "tenant-a"}) {
            for (MockHttpServletRequestBuilder route : allRoutes()) {
                mvc.perform(route.header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("am-1", "Admin").tenant(tid).bearer()))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
            }
        }
        verifyNoInteractions(service);
    }

    @Test
    void jwtWithoutTidClaimIsForbidden() throws Exception {
        MockMvc withContext = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (MockHttpServletRequestBuilder route : allRoutes()) {
            withContext.perform(route.with(jwt().jwt(token -> token.subject("am-1"))
                            .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CPQ.User", "SalesVP", "DealDesk", "CFO", "Legal", "InstalledBase.Read",
            "Internal.Invoke", ""})
    void tokenWithoutAdminRoleIsForbiddenOnAllRoutes(String role) throws Exception {
        String[] roles = role.isEmpty() ? new String[0] : new String[] {role};
        for (MockHttpServletRequestBuilder route : allRoutes()) {
            mvc.perform(route.header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", roles).bearer()))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @Test
    void adminRequestsDeriveTenantAndActorFromTokenAndReturn201Or200() throws Exception {
        when(service.getRenewalCandidates(any(), any(), any())).thenReturn(List.of());
        RenewalOpportunityDto createdDto = sampleDto(true);
        RenewalOpportunityDto repeatDto = sampleDto(false);
        when(service.createRenewalOpportunity(any(), any(), eq(CONTRACT), any()))
                .thenReturn(createdDto, repeatDto);

        mvc.perform(get("/api/v1/contracts/renewal-candidates")
                        .param("windowStart", "2026-12-01")
                        .param("windowEnd", "2026-12-31")
                        .header("X-Tenant-Id", "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", "Admin").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mvc.perform(post("/api/v1/contracts/" + CONTRACT + "/renewal-opportunity")
                        .header("X-Actor-Id", "spoofed-actor")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", "Admin").bearer()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.created").value(true));

        mvc.perform(post("/api/v1/contracts/" + CONTRACT + "/renewal-opportunity")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", "Admin").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.created").value(false));

        verify(service).getRenewalCandidates(
                UUID.fromString(TestTokens.TENANT), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));
        verify(service, Mockito.times(2)).createRenewalOpportunity(
                UUID.fromString(TestTokens.TENANT), TestTokens.oidOf("am-1"), CONTRACT, null);
    }

    @Test
    void crossTenantContractReturnsNotFound() throws Exception {
        when(service.createRenewalOpportunity(any(), any(), eq(CONTRACT), any()))
                .thenThrow(new ResourceNotFoundException("Contract not found"));

        mvc.perform(post("/api/v1/contracts/" + CONTRACT + "/renewal-opportunity")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", "Admin").bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }

    private static RenewalOpportunityDto sampleDto(boolean created) {
        return new RenewalOpportunityDto(
                UUID.randomUUID(), CONTRACT, "C-1", UUID.randomUUID(), "CUST-1",
                LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31),
                12, "USD", new BigDecimal("10000.00"), new BigDecimal("10000.00"),
                "SAME", new BigDecimal("0.0000"), "CONTRACTED_NET", "DEFAULT",
                false, false, null, null, RenewalOpportunityStatus.OPEN, created, Instant.now(), "am-1");
    }
}
