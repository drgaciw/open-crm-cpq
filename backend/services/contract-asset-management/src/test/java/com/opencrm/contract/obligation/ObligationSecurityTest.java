package com.opencrm.contract.obligation;

import com.opencrm.contract.config.GlobalExceptionHandler;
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

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-463. Every obligation route needs {@code Admin}, and its tenant is the verified token's {@code tid}. */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ObligationSecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
class ObligationSecurityTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ObligationController.class, ObligationSecurityConfiguration.class,
            GlobalExceptionHandler.class})
    static class App {
        @Bean
        ObligationService obligationService() {
            return Mockito.mock(ObligationService.class);
        }
    }

    private static final UUID CONTRACT = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
    private static final UUID OBLIGATION = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObligationService service;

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
                post("/api/v1/contracts/" + CONTRACT + "/obligations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"SLA\",\"title\":\"x\"}"),
                get("/api/v1/contracts/" + CONTRACT + "/obligations"),
                post("/api/v1/obligations/" + OBLIGATION + ":fulfil"));
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        for (MockHttpServletRequestBuilder route : allRoutes()) {
            mvc.perform(route).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
    }

    @Test
    void aSignedTokenWithABlankOrNonGuidTidIsForbidden() throws Exception {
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
    void aJwtWithoutATidClaimIsForbidden() throws Exception {
        MockMvc withContext = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (MockHttpServletRequestBuilder route : allRoutes()) {
            withContext.perform(route.with(jwt().jwt(token -> token.subject("am-1"))
                            .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        }
        verifyNoInteractions(service);
    }

    /** C16: each role without the grant, on each action. An empty name is a signed token with no app role. */
    @ParameterizedTest
    @ValueSource(strings = {"CPQ.User", "SalesVP", "DealDesk", "CFO", "Legal", "InstalledBase.Read",
            "Internal.Invoke", ""})
    void aTokenWithoutTheAdminRoleCannotRecordListOrFulfil(String role) throws Exception {
        String[] roles = role.isEmpty() ? new String[0] : new String[] {role};
        for (MockHttpServletRequestBuilder route : allRoutes()) {
            mvc.perform(route.header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", roles).bearer()))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @Test
    void tenantAndActorComeFromTheTokenNotFromHeaders() throws Exception {
        when(service.list(any(), any())).thenReturn(List.of());

        mvc.perform(get("/api/v1/contracts/" + CONTRACT + "/obligations")
                        .header("X-Tenant-Id", "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", "Admin").bearer()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/obligations/" + OBLIGATION + ":fulfil")
                        .header("X-Actor-Id", "someone-else")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("am-1", "Admin").bearer()))
                .andExpect(status().isOk());

        verify(service).list(UUID.fromString(TestTokens.TENANT), CONTRACT);
        verify(service).fulfil(UUID.fromString(TestTokens.TENANT), TestTokens.oidOf("am-1"), OBLIGATION);
    }
}
