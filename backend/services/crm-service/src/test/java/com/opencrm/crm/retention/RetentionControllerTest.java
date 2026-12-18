package com.opencrm.crm.retention;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.config.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tenant always comes from the verified token; a request value can only repeat it (DoD C17 / P03). */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
class RetentionControllerTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String RECORD = "3f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f";

    @Mock
    private RetentionPolicyService policyService;
    @Mock
    private LegalHoldService legalHoldService;

    @InjectMocks
    private RetentionController controller;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void policiesAreReadForTheTokensTenant() throws Exception {
        signIn(TENANT_A);
        when(policyService.list(TENANT_A)).thenReturn(List.of(new RetentionPolicyResponse(
                RetentionRecordType.CONTACT, 90, RetentionPolicyResponse.Source.DEFAULT, null, null)));

        mvc.perform(get("/api/v1/retention/policies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].recordType").value("CONTACT"))
                .andExpect(jsonPath("$.data[0].retentionDays").value(90))
                .andExpect(jsonPath("$.data[0].source").value("DEFAULT"));
    }

    @Test
    void anotherTenantInTheQueryIsRefused() throws Exception {
        signIn(TENANT_A);

        mvc.perform(get("/api/v1/retention/policies").param("tenant", TENANT_B))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_MISMATCH"));
        mvc.perform(get("/api/v1/retention/legal-holds").param("tenant", TENANT_B))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_MISMATCH"));
        mvc.perform(put("/api/v1/retention/policies/CONTACT").param("tenant", TENANT_B)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"retentionDays\":30}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/retention/legal-holds").param("tenant", TENANT_B)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordType\":\"CONTACT\",\"recordId\":\"" + RECORD + "\",\"reason\":\"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/retention/legal-holds/h-1/release").param("tenant", TENANT_B)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(policyService, legalHoldService);
    }

    @Test
    void aTokenWithoutTenantIsRefused() throws Exception {
        signIn(null);

        mvc.perform(get("/api/v1/retention/legal-holds"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        verifyNoInteractions(legalHoldService);
    }

    @Test
    void anotherTenantsHoldIsNotFound() throws Exception {
        signIn(TENANT_B);
        when(legalHoldService.release(eq(TENANT_B), eq("h-1"), any()))
                .thenThrow(new ResourceNotFoundException("Legal hold", "h-1"));

        mvc.perform(post("/api/v1/retention/legal-holds/h-1/release")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"done\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void placingANewHoldIs201AndRepeatingItIs200() throws Exception {
        signIn(TENANT_A);
        LegalHoldStore.HoldRow row = new LegalHoldStore.HoldRow("h-1", TENANT_A, RetentionRecordType.CONTACT,
                RECORD, "Matter 7", "user:alice", Instant.parse("2026-12-05T12:00:00Z"), null, null, null);
        when(legalHoldService.place(eq(TENANT_A), any()))
                .thenReturn(new LegalHoldService.PlaceResult(row, true))
                .thenReturn(new LegalHoldService.PlaceResult(row, false));
        String body = "{\"recordType\":\"CONTACT\",\"recordId\":\"" + RECORD + "\",\"reason\":\"Matter 7\"}";

        mvc.perform(post("/api/v1/retention/legal-holds").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.holdId").value("h-1"))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.tenant").doesNotExist());
        mvc.perform(post("/api/v1/retention/legal-holds").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    @Test
    void aHoldNeedsAReason() throws Exception {
        signIn(TENANT_A);

        mvc.perform(post("/api/v1/retention/legal-holds").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordType\":\"CONTACT\",\"recordId\":\"" + RECORD + "\",\"reason\":\" \"}"))
                .andExpect(status().isUnprocessableContent());
        verifyNoInteractions(legalHoldService);
    }

    @Test
    void settingAPolicyPassesThePathTypeThrough() throws Exception {
        signIn(TENANT_A);
        when(policyService.set(eq(TENANT_A), eq("DEAL"), any())).thenReturn(new RetentionPolicyResponse(
                RetentionRecordType.DEAL, 30, RetentionPolicyResponse.Source.CONFIGURED, null, "user:alice"));

        mvc.perform(put("/api/v1/retention/policies/DEAL")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"retentionDays\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.retentionDays").value(30));
        verify(policyService).set(eq(TENANT_A), anyString(), any());
    }

    private static void signIn(String tid) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").subject("alice");
        if (tid != null) {
            jwt.claim("tid", tid);
        } else {
            jwt.claim("oid", "alice");
        }
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt.build()));
    }
}
