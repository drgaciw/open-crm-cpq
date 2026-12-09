package com.opencrm.contract.migrationphase;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.CoexistenceCheckResponse;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseExpansionValidationResponse;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseManifestPreviewResponse;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-598 {@link MigrationPhaseManifestController}:
 * strictly Admin-only, 403 for non-Admin/roleless, 401 for anonymous, 403 TENANT_REQUIRED for missing {@code tid}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = MigrationPhaseAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
@DisplayName("DRG-598 MigrationPhaseManifest Admin-only RS256 authorization tests")
class MigrationPhaseAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final MigrationPhaseManifestService SERVICE = mock(MigrationPhaseManifestService.class);

    private static final String PREVIEW_BODY = """
            {"executionDate":"2026-10-02","windowEndDate":"2026-12-31"}
            """;
    private static final String EXPANSION_BODY = """
            {"ownerApprovalActor":"drg","ownerApprovalTimestamp":"2026-12-08T20:05:00Z","restorePointId":"rp-1","dryRunVerified":true}
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            MigrationPhaseSecurityConfiguration.class,
            MigrationPhaseManifestController.class
    })
    static class App {
        @Bean
        MigrationPhaseManifestService migrationPhaseManifestService() {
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
        when(SERVICE.previewPhaseManifest(any(), any())).thenReturn(new PhaseManifestPreviewResponse(
                LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 2), LocalDate.of(2026, 12, 31),
                List.of(1L), List.of(2L), false, false, false, true, false, true, true));
        when(SERVICE.validateExpansion(any(), any())).thenReturn(new PhaseExpansionValidationResponse(
                true, false, false, false, false, true, false, true, true,
                "drg", Instant.parse("2026-12-08T20:05:00Z"), "rp-1", List.of(2L), List.of()));
        when(SERVICE.checkCoexistence(any(), any())).thenReturn(new CoexistenceCheckResponse(
                10L, null, false, false, "CURRENT"));
    }

    @Test
    @DisplayName("Admin with valid tid succeeds across preview, validate-expansion, and coexistence")
    void adminWithTidSucceeds() throws Exception {
        String admin = TestTokens.user("admin-598", "Admin").tenant(TENANT_A.toString()).bearer();

        mvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PREVIEW_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.backfillInvoked").value(false));

        mvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/validate-expansion")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EXPANSION_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expansionValidated").value(true));

        mvc.perform(get(MigrationPhaseManifestController.BASE_PATH + "/coexistence/10")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.acceptancePath").value("CURRENT"));
    }

    @Test
    @DisplayName("Anonymous gets 401; non-Admin/roleless get 403; Admin without tid gets 403 TENANT_REQUIRED")
    void nonAdminAnonymousAndMissingTidFailClosed() throws Exception {
        String cpqUser = TestTokens.user("rep-598", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String dealDesk = TestTokens.user("dd-598", "DealDesk").tenant(TENANT_A.toString()).bearer();
        String roleless = TestTokens.user("nobody-598").tenant(TENANT_A.toString()).bearer();
        String adminNoTid = TestTokens.user("admin-notid", "Admin").tenant("").bearer();

        mvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                        .contentType(MediaType.APPLICATION_JSON).content(PREVIEW_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/validate-expansion")
                        .contentType(MediaType.APPLICATION_JSON).content(EXPANSION_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(MigrationPhaseManifestController.BASE_PATH + "/coexistence/10"))
                .andExpect(status().isUnauthorized());

        for (String token : List.of(cpqUser, dealDesk, roleless)) {
            mvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON).content(PREVIEW_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/validate-expansion")
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON).content(EXPANSION_BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(get(MigrationPhaseManifestController.BASE_PATH + "/coexistence/10")
                            .header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden());
        }

        mvc.perform(post(MigrationPhaseManifestController.BASE_PATH + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, adminNoTid)
                        .contentType(MediaType.APPLICATION_JSON).content(PREVIEW_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        verifyNoInteractions(SERVICE);
    }
}
