package com.opencrm.order.licence;

import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(
        classes = LicenceDeterminationControllerSecurityTest.TestApp.class,
        initializers = ConfigDataApplicationContextInitializer.class
)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.saga.enabled=true"
})
@DisplayName("DRG-495 LicenceDeterminationController ADR-016 RBAC & tenant security tests")
class LicenceDeterminationControllerSecurityTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";

    @Configuration
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            LicenceDeterminationSecurityConfiguration.class,
            LicenceDeterminationController.class
    })
    static class TestApp {
        @Bean
        LicenseDeterminationService licenseDeterminationService() {
            return Mockito.mock(LicenseDeterminationService.class);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private LicenseDeterminationService service;

    private MockMvc mvc;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        orderId = UUID.randomUUID();
    }

    @Test
    @DisplayName("anonymous gets 401; roleless, service token, non-GET/unknown paths, and CPQ.User on /clear get 403")
    void enforcesAuthenticationAndRoleAllowlist() throws Exception {
        mvc.perform(get("/api/v1/orders/{id}/licence", orderId)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/orders/{id}/licence/determine", orderId)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/orders/{id}/licence/clear", orderId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"licenceReference\":\"LIC-1\"}"))
                .andExpect(status().isUnauthorized());

        String roleless = TestTokens.user("nobody").tenant(TENANT_A).bearer();
        String serviceToken = TestTokens.service("svc", "Internal.Invoke").tenant(TENANT_A).bearer();
        String cpqUser = TestTokens.user("rep", "CPQ.User").tenant(TENANT_A).bearer();
        String admin = TestTokens.user("admin", "Admin").tenant(TENANT_A).bearer();

        mvc.perform(get("/api/v1/orders/{id}/licence", orderId).header(HttpHeaders.AUTHORIZATION, roleless))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/orders/{id}/licence", orderId).header(HttpHeaders.AUTHORIZATION, serviceToken))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/orders/{id}/licence/clear", orderId)
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"licenceReference\":\"LIC-1\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/orders/{id}/licence", orderId).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/orders/{id}/licence/unknown", orderId).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("missing tid returns 403; authorized roles read, determine, clear with JWT actor, and receive 404 on foreign order")
    void enforcesVerifiedTenantClaimAndAuthorizedOperations() throws Exception {
        String noTid = TestTokens.user("admin", "Admin").tenant("").bearer();
        mvc.perform(get("/api/v1/orders/{id}/licence", orderId).header(HttpHeaders.AUTHORIZATION, noTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("LICENCE_ACCESS_DENIED"));

        OrderLicenceDetermination required = new OrderLicenceDetermination(
                UUID.randomUUID(), TENANT_A, orderId, UUID.randomUUID(), "CN", "ENCRYPTION", "5A002.a.1",
                LicenceDeterminationStatus.LICENCE_REQUIRED, "R-CN-ENC", "BIS_IVL", "US_BIS",
                "Export licence required", null, null, Instant.parse("2026-12-12T10:00:00Z"), null);
        when(service.getLicenseRequirement(TENANT_A, orderId)).thenReturn(required);

        for (String role : List.of("Admin", "DealDesk", "SalesVP", "CFO", "CPQ.User")) {
            mvc.perform(get("/api/v1/orders/{id}/licence", orderId)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("u-" + role, role).tenant(TENANT_A).bearer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("LICENCE_REQUIRED"))
                    .andExpect(jsonPath("$.data.matchedRuleCode").value("R-CN-ENC"))
                    .andExpect(jsonPath("$.data.authority").value("US_BIS"));
        }

        OrderLicenceDetermination cleared = new OrderLicenceDetermination(
                required.id(), TENANT_A, orderId, required.sagaId(), "CN", "ENCRYPTION", "5A002.a.1",
                LicenceDeterminationStatus.CLEARED_BY_LICENCE, "R-CN-ENC", "BIS_IVL", "US_BIS",
                "Export licence required", "BIS-2026-123", "user:desk-officer",
                required.determinedAt(), Instant.parse("2026-12-12T11:00:00Z"));
        when(service.recordLicenceClearance(eq(TENANT_A), eq(orderId), eq("BIS-2026-123"), anyString()))
                .thenReturn(cleared);

        mvc.perform(post("/api/v1/orders/{id}/licence/clear", orderId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-officer", "DealDesk").tenant(TENANT_A).bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"licenceReference\":\"BIS-2026-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLEARED_BY_LICENCE"))
                .andExpect(jsonPath("$.data.licenceReference").value("BIS-2026-123"));
        ArgumentCaptor<String> actorCaptor = ArgumentCaptor.forClass(String.class);
        verify(service).recordLicenceClearance(eq(TENANT_A), eq(orderId), eq("BIS-2026-123"), actorCaptor.capture());
        assertThat(actorCaptor.getValue()).matches("^user:[0-9a-f-]{36}$");

        UUID foreignOrder = UUID.randomUUID();
        when(service.getLicenseRequirement(TENANT_A, foreignOrder))
                .thenThrow(new LicenceDeterminationNotFoundException(foreignOrder));
        mvc.perform(get("/api/v1/orders/{id}/licence", foreignOrder)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("admin", "Admin").tenant(TENANT_A).bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("LICENCE_DETERMINATION_NOT_FOUND"));
    }
}
