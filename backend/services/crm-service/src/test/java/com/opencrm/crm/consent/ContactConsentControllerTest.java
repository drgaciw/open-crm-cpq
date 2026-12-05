package com.opencrm.crm.consent;

import com.opencrm.crm.config.GlobalExceptionHandler;
import com.opencrm.crm.fields.FixtureTenants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-308: consent routes under /api/v1/contacts/{id}/consents. Tenant is the verified JWT tid.
 */
@ExtendWith(MockitoExtension.class)
class ContactConsentControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:15:30Z");

    @Mock
    private ContactConsentService service;

    @InjectMocks
    private ContactConsentController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("POST records consent for the token tenant and answers 201")
    void recordAnswersCreated() throws Exception {
        signIn(FixtureTenants.A);
        when(service.record(eq(4L), eq(FixtureTenants.A), any()))
                .thenReturn(response(ConsentStatus.GRANTED, "web_form"));

        mockMvc.perform(post("/api/v1/contacts/4/consents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"marketing_email\",\"source\":\"web_form\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.purpose").value("marketing_email"))
                .andExpect(jsonPath("$.data.status").value("GRANTED"))
                .andExpect(jsonPath("$.data.source").value("web_form"))
                .andExpect(jsonPath("$.data.occurredAt").exists());
    }

    @Test
    @DisplayName("POST revoke answers 200 with status REVOKED")
    void revokeAnswersOk() throws Exception {
        signIn(FixtureTenants.A);
        when(service.revoke(eq(4L), eq("marketing_email"), eq(FixtureTenants.A), any()))
                .thenReturn(response(ConsentStatus.REVOKED, "unsubscribe_link"));

        mockMvc.perform(post("/api/v1/contacts/4/consents/marketing_email/revoke")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"unsubscribe_link\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REVOKED"));
    }

    @Test
    @DisplayName("GET lists the token tenant's consent history")
    void historyIsListed() throws Exception {
        signIn(FixtureTenants.A);
        when(service.history(4L, FixtureTenants.A))
                .thenReturn(List.of(response(ConsentStatus.REVOKED, "unsubscribe_link"),
                        response(ConsentStatus.GRANTED, "web_form")));

        mockMvc.perform(get("/api/v1/contacts/4/consents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("REVOKED"))
                .andExpect(jsonPath("$.data[1].status").value("GRANTED"));
    }

    @Test
    @DisplayName("C17: a tenant query value other than the token tid is 403 TENANT_MISMATCH")
    void foreignTenantParameterIsRefused() throws Exception {
        signIn(FixtureTenants.B);

        mockMvc.perform(get("/api/v1/contacts/4/consents").param("tenant", FixtureTenants.A))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_MISMATCH"));
        mockMvc.perform(post("/api/v1/contacts/4/consents/marketing_email/revoke")
                        .param("tenant", FixtureTenants.A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"unsubscribe_link\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("C17: no tid on the token is 403 TENANT_REQUIRED")
    void missingTenantIsRefused() throws Exception {
        mockMvc.perform(post("/api/v1/contacts/4/consents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"marketing_email\",\"source\":\"web_form\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("AC1: purpose and source are required; a malformed purpose is 422")
    void purposeAndSourceAreValidated() throws Exception {
        signIn(FixtureTenants.A);

        mockMvc.perform(post("/api/v1/contacts/4/consents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"web_form\"}"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(post("/api/v1/contacts/4/consents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"marketing_email\"}"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(post("/api/v1/contacts/4/consents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"not a key!\",\"source\":\"web_form\"}"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(post("/api/v1/contacts/4/consents/marketing_email/revoke")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableContent());
        verifyNoInteractions(service);
    }

    private static ConsentResponse response(ConsentStatus status, String source) {
        return new ConsentResponse("11111111-1111-1111-1111-111111111111", "marketing_email", status, source,
                NOW, "oid-fixture-user");
    }

    private static void signIn(String tenant) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject("fixture-user")
                .claim("oid", "oid-fixture-user")
                .claim("tid", tenant)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
