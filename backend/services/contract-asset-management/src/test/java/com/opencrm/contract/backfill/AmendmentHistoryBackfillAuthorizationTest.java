package com.opencrm.contract.backfill;

import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.ApplyResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.CompensateResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.DryRunResult;
import com.opencrm.contract.config.GlobalExceptionHandler;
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

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-566 {@link AmendmentHistoryBackfillController}:
 * Admin-only access, 403 for non-Admin/roleless, 401 for anonymous, and 403 TENANT_REQUIRED for missing {@code tid}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AmendmentHistoryBackfillAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
@DisplayName("DRG-566 AmendmentHistoryBackfill Admin-only RS256 authorization tests")
class AmendmentHistoryBackfillAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final AmendmentHistoryBackfillService SERVICE = mock(AmendmentHistoryBackfillService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            AmendmentHistoryBackfillSecurityConfiguration.class,
            AmendmentHistoryBackfillController.class
    })
    static class App {
        @Bean
        AmendmentHistoryBackfillService amendmentHistoryBackfillService() {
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
        when(SERVICE.dryRun(any())).thenReturn(
                new DryRunResult(1L, 1L, 2L, AmendmentHistoryBackfillService.MARKER, false));
        when(SERVICE.apply(any(), anyBoolean())).thenReturn(
                new ApplyResult(2L, AmendmentHistoryBackfillService.MARKER, false));
        when(SERVICE.compensate(any())).thenReturn(
                new CompensateResult(2L, AmendmentHistoryBackfillService.MARKER));
    }

    @Test
    @DisplayName("Admin with valid tid can invoke dry-run, apply, and compensate")
    void adminWithTidSucceeds() throws Exception {
        String token = TestTokens.user("admin-1", "Admin").tenant(TENANT_A.toString()).bearer();

        mvc.perform(get(AmendmentHistoryBackfillController.BASE_PATH + "/dry-run")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCandidates").value(2));

        mvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRunConfirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.insertedCount").value(2));

        mvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/compensate")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.removedCount").value(2));
    }

    @Test
    @DisplayName("Non-Admin roles and roleless callers get 403; anonymous gets 401; missing tid gets 403 TENANT_REQUIRED")
    void nonAdminAnonymousAndMissingTidFailClosed() throws Exception {
        String cpqUser = TestTokens.user("rep-1", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String roleless = TestTokens.user("user-1").tenant(TENANT_A.toString()).bearer();
        String adminNoTid = TestTokens.user("admin-notid", "Admin").tenant("").bearer();

        // Anonymous -> 401
        mvc.perform(get(AmendmentHistoryBackfillController.BASE_PATH + "/dry-run"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/apply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRunConfirmed\":true}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/compensate"))
                .andExpect(status().isUnauthorized());

        // CPQ.User -> 403
        mvc.perform(get(AmendmentHistoryBackfillController.BASE_PATH + "/dry-run")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());
        mvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/apply")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRunConfirmed\":true}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(AmendmentHistoryBackfillController.BASE_PATH + "/compensate")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());

        // Roleless -> 403
        mvc.perform(get(AmendmentHistoryBackfillController.BASE_PATH + "/dry-run")
                        .header(HttpHeaders.AUTHORIZATION, roleless))
                .andExpect(status().isForbidden());

        // Admin missing tid -> 403 TENANT_REQUIRED
        mvc.perform(get(AmendmentHistoryBackfillController.BASE_PATH + "/dry-run")
                        .header(HttpHeaders.AUTHORIZATION, adminNoTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        verifyNoInteractions(SERVICE);
    }
}
