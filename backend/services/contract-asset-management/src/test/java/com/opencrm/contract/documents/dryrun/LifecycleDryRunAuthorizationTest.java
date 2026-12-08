package com.opencrm.contract.documents.dryrun;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunApplyOutcome;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunAuditDisposition;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunMode;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPins;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPreviewResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.ReversibilityCheckResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.ReversibilityRemedy;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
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

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = LifecycleDryRunAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@DisplayName("DRG-551 /api/v1/contracts/lifecycle-dry-run RS256 RBAC & tid tests")
class LifecycleDryRunAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID DOC_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String PREVIEW_PATH = LifecycleDryRunController.PATH + "/preview";
    private static final String REVERSIBILITY_PATH = LifecycleDryRunController.PATH + "/reversibility/" + DOC_ID;
    private static final String BODY = "{\"contractId\":\"" + CONTRACT_ID + "\"}";

    private static final LifecycleDryRunService DRY_RUN = mock(LifecycleDryRunService.class);
    private static final LifecycleReversibleCheckService REVERSIBLE = mock(LifecycleReversibleCheckService.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            LifecycleDryRunSecurityConfiguration.class,
            LifecycleDryRunController.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean LifecycleDryRunService lifecycleDryRunService() { return DRY_RUN; }
        @Bean LifecycleReversibleCheckService lifecycleReversibleCheckService() { return REVERSIBLE; }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(DRY_RUN, REVERSIBLE);
        when(DRY_RUN.preview(any(), any())).thenReturn(new DryRunPreviewResponse(
                true, false, false, DryRunMode.LIFECYCLE_CHANGE_PREVIEW,
                new DryRunPins(CONTRACT_ID, 42L, "pb-1", "pol-1", null), null,
                1L, 2L, DryRunApplyOutcome.WOULD_APPLY, List.of(),
                new DryRunAuditDisposition(false, false, "NO_DOCUMENT_CHAIN_ROW")));
        when(REVERSIBLE.checkReversibility(any(), any())).thenReturn(new ReversibilityCheckResponse(
                DOC_ID, CONTRACT_ID, AmendmentDocumentStatus.DRAFT, 1,
                ReversibilityRemedy.REMEDY_NEW_REVISION, true, false, false, false, "revise"));
    }

    @Test
    @DisplayName("anonymous 401, roleless 403, missing tid 403 TENANT_REQUIRED, commercial roles 200")
    void rbacAndTidMatrix() throws Exception {
        mvc.perform(post(PREVIEW_PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(REVERSIBILITY_PATH))
                .andExpect(status().isUnauthorized());

        String noRole = TestTokens.user("bob").tenant(TENANT_A.toString()).bearer();
        mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(REVERSIBILITY_PATH).header(HttpHeaders.AUTHORIZATION, noRole))
                .andExpect(status().isForbidden());

        String missingTid = TestTokens.user("alice", "CPQ.User").tenant("").bearer();
        mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, missingTid)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            String bearer = TestTokens.user("u-" + role, role).tenant(TENANT_A.toString()).bearer();
            mvc.perform(post(PREVIEW_PATH).header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.dryRun").value(true))
                    .andExpect(jsonPath("$.data.persisted").value(false));
            mvc.perform(get(REVERSIBILITY_PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.remedy").value("REMEDY_NEW_REVISION"));
        }

        // Catch-all DELETE refused for non-Admin
        mvc.perform(delete(LifecycleDryRunController.PATH)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("rep", "CPQ.User").tenant(TENANT_A.toString()).bearer()))
                .andExpect(status().isForbidden());
    }
}
