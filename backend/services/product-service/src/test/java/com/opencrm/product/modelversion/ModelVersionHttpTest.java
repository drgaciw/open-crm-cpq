package com.opencrm.product.modelversion;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.product.config.GlobalExceptionHandler;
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
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-314 / BC-18-01 over HTTP: the real controller, service and security chain (TestTokens-signed JWTs through
 * the OpenCrmSecurityCustomizer rules); only persistence and the outbox are mocks. The caller's tenant comes from
 * the token's {@code tid} claim, never from a header or body.
 *
 * <p>C16: TagVersion and ActivateVersion (POST) are Admin-only; reads are any authenticated caller.
 * C17: a caller from another tenant gets 404 on every id-addressed route and on GetActiveVersion, and nothing is
 * written. The role check runs before tenant resolution: a non-Admin gets 403 for a foreign id too, and the
 * repositories are never touched.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ModelVersionHttpTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class ModelVersionHttpTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final String HASH = "sha256:" + "a".repeat(64);
    private static final String TAGS = "/api/v1/model-versions/mv-1/tags";
    private static final String ACTIVATIONS = "/api/v1/model-versions/mv-1/activations";
    private static final String ACTIVE = "/api/v1/model-versions/active?artefactType=CATALOG&artefactKey=catalog";
    private static final String TAG_BODY = "{\"tag\":\"stable\"}";
    private static final String ACTIVATE_BODY = "{\"environment\":\"production\"}";

    private static final ModelVersionRepository VERSIONS = mock(ModelVersionRepository.class);
    private static final ModelVersionTagRepository TAG_ROWS = mock(ModelVersionTagRepository.class);
    private static final ModelVersionActivationRepository ACTIVATION_ROWS =
            mock(ModelVersionActivationRepository.class);
    private static final OutboxEventPublisher OUTBOX = mock(OutboxEventPublisher.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, com.opencrm.product.security.ModelVersionWriteAuthorization.class,
            ModelVersionController.class, ModelVersionService.class})
    static class App {
        @Bean
        ModelVersionRepository modelVersionRepository() {
            return VERSIONS;
        }

        @Bean
        ModelVersionTagRepository modelVersionTagRepository() {
            return TAG_ROWS;
        }

        @Bean
        ModelVersionActivationRepository modelVersionActivationRepository() {
            return ACTIVATION_ROWS;
        }

        @Bean
        OutboxEventPublisher outboxEventPublisher() {
            return OUTBOX;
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
        reset(VERSIONS, TAG_ROWS, ACTIVATION_ROWS, OUTBOX);
        ModelVersion version = ModelVersion.builder().tenantId(TENANT_A).artefactType(ArtefactType.CATALOG)
                .artefactKey("catalog").ownerVersionRef("7").contentHash(HASH).versionTag("v1").changeSet("[]")
                .build();
        version.setId(1L);
        version.setUuid("mv-1");
        // Tenant A owns mv-1; any other tenant (including none) finds nothing, exactly like an unknown id.
        when(VERSIONS.findOwned("mv-1", TENANT_A)).thenReturn(Optional.of(version));
        when(VERSIONS.findById(1L)).thenReturn(Optional.of(version));
        when(TAG_ROWS.findTagsOf(1L)).thenReturn(List.of("v1"));
        when(TAG_ROWS.save(any(ModelVersionTag.class))).thenAnswer(call -> call.getArgument(0));
        when(ACTIVATION_ROWS.save(any(ModelVersionActivation.class))).thenAnswer(call -> call.getArgument(0));
        ModelVersionActivation live = ModelVersionActivation.builder().modelVersionId(1L).tenantId(TENANT_A)
                .artefactType(ArtefactType.CATALOG).artefactKey("catalog").environment("production").build();
        when(ACTIVATION_ROWS.findLatest(TENANT_A, ArtefactType.CATALOG, "catalog", "production"))
                .thenReturn(Optional.of(live));
    }

    // ---- Admin of the owning tenant -------------------------------------------------------------------------

    @Test
    void adminOfOwningTenantTagsAVersion() throws Exception {
        asCaller(TAGS, admin(TENANT_A), TAG_BODY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.versionId").value("mv-1"))
                .andExpect(jsonPath("$.data.contentHash").value(HASH));
        verify(TAG_ROWS).save(any(ModelVersionTag.class));
    }

    @Test
    void adminOfOwningTenantActivatesAVersion() throws Exception {
        asCaller(ACTIVATIONS, admin(TENANT_A), ACTIVATE_BODY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.environment").value("production"))
                .andExpect(jsonPath("$.data.version.versionId").value("mv-1"));
        verify(ACTIVATION_ROWS).save(any(ModelVersionActivation.class));
    }

    // ---- C17: cross tenant ------------------------------------------------------------------------------------

    @Test
    void crossTenantTagIs404AndWritesNothing() throws Exception {
        asCaller(TAGS, admin(TENANT_B), TAG_BODY).andExpect(status().isNotFound());
        verify(TAG_ROWS, never()).save(any());
    }

    @Test
    void crossTenantActivateIs404AndWritesNothing() throws Exception {
        asCaller(ACTIVATIONS, admin(TENANT_B), ACTIVATE_BODY).andExpect(status().isNotFound());
        verify(ACTIVATION_ROWS, never()).save(any());
    }

    @Test
    void crossTenantReadByIdIs404() throws Exception {
        mvc.perform(get("/api/v1/model-versions/mv-1")
                        .header(HttpHeaders.AUTHORIZATION, user(TENANT_B, "CPQ.User")))
                .andExpect(status().isNotFound());
    }

    @Test
    void crossTenantGetActiveIs404() throws Exception {
        mvc.perform(get(ACTIVE).header(HttpHeaders.AUTHORIZATION, user(TENANT_B, "CPQ.User")))
                .andExpect(status().isNotFound());
    }

    @Test
    void foreignAndUnknownIdsLookTheSame() throws Exception {
        String foreign = mvc.perform(get("/api/v1/model-versions/mv-1")
                        .header(HttpHeaders.AUTHORIZATION, user(TENANT_B, "CPQ.User")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        String unknown = mvc.perform(get("/api/v1/model-versions/no-such-version")
                        .header(HttpHeaders.AUTHORIZATION, user(TENANT_B, "CPQ.User")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        // Same body once the echoed id and the timestamp are removed: a 404 never says which case it was.
        org.assertj.core.api.Assertions.assertThat(normalise(foreign, "mv-1")).isEqualTo(normalise(unknown, "no-such-version"));
    }

    private static String normalise(String body, String id) {
        return body.replace(id, "<id>").replaceAll("\"timestamp\":\"[^\"]*\"", "");
    }

    // ---- C16: roles, checked before tenant resolution ---------------------------------------------------------

    @ParameterizedTest(name = "{0} tag is 403")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "InstalledBase.Read", "NotARealRole"})
    void nonAdminTagIs403(String role) throws Exception {
        asCaller(TAGS, user(TENANT_A, role), TAG_BODY).andExpect(status().isForbidden());
        verify(TAG_ROWS, never()).save(any());
    }

    @ParameterizedTest(name = "{0} activate is 403")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "InstalledBase.Read", "NotARealRole"})
    void nonAdminActivateIs403(String role) throws Exception {
        asCaller(ACTIVATIONS, user(TENANT_A, role), ACTIVATE_BODY).andExpect(status().isForbidden());
        verify(ACTIVATION_ROWS, never()).save(any());
    }

    @Test
    void roleIsCheckedBeforeTenant_foreignTenantNonAdminIs403NotLookedUp() throws Exception {
        asCaller(TAGS, user(TENANT_B, "CPQ.User"), TAG_BODY).andExpect(status().isForbidden());
        asCaller(ACTIVATIONS, user(TENANT_B, "DealDesk"), ACTIVATE_BODY).andExpect(status().isForbidden());
        verifyNoInteractions(VERSIONS, TAG_ROWS, ACTIVATION_ROWS, OUTBOX);
    }

    @Test
    void internalInvokeServiceTokenCannotWrite() throws Exception {
        asCaller(TAGS, TestTokens.service("catalog", "Internal.Invoke").tenant(TENANT_A).bearer(), TAG_BODY)
                .andExpect(status().isForbidden());
        asCaller(ACTIVATIONS, TestTokens.service("catalog", "Internal.Invoke").tenant(TENANT_A).bearer(), ACTIVATE_BODY)
                .andExpect(status().isForbidden());
        verifyNoInteractions(VERSIONS);
    }

    @Test
    void anonymousIs401OnEveryRoute() throws Exception {
        mvc.perform(post(TAGS).contentType(MediaType.APPLICATION_JSON).content(TAG_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(ACTIVATIONS).contentType(MediaType.APPLICATION_JSON).content(ACTIVATE_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(ACTIVE)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/model-versions/mv-1")).andExpect(status().isUnauthorized());
        verifyNoInteractions(VERSIONS, TAG_ROWS, ACTIVATION_ROWS, OUTBOX);
    }

    @Test
    void thereIsNoHttpCreateEndpoint() throws Exception {
        // DRG-314 P8: creation is the owners' event path. POST on the collection is not routed (405/404).
        int status = asCaller("/api/v1/model-versions", admin(TENANT_A), "{}").andReturn().getResponse().getStatus();
        org.assertj.core.api.Assertions.assertThat(status).as("no 2xx on POST /api/v1/model-versions").isGreaterThanOrEqualTo(400);
        verify(VERSIONS, never()).save(any());
    }

    // ---- AC3 and reads ----------------------------------------------------------------------------------------

    @Test
    void anyAuthenticatedCallerOfTheTenantReadsTheActiveVersion() throws Exception {
        mvc.perform(get(ACTIVE).header(HttpHeaders.AUTHORIZATION, user(TENANT_A, "CPQ.User")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.environment").value("production"))
                .andExpect(jsonPath("$.data.version.versionId").value("mv-1"))
                .andExpect(jsonPath("$.data.version.contentHash").value(HASH));
    }

    @Test
    void getActiveWithNothingActivatedIs404() throws Exception {
        when(ACTIVATION_ROWS.findLatest(eq(TENANT_A), eq(ArtefactType.CATALOG), eq("catalog"), eq("production")))
                .thenReturn(Optional.empty());
        mvc.perform(get(ACTIVE).header(HttpHeaders.AUTHORIZATION, user(TENANT_A, "CPQ.User")))
                .andExpect(status().isNotFound());
    }

    @Test
    void anyAuthenticatedCallerOfTheTenantReadsAVersion() throws Exception {
        mvc.perform(get("/api/v1/model-versions/mv-1").header(HttpHeaders.AUTHORIZATION, user(TENANT_A, "CFO")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tags[0]").value("v1"));
    }

    // ---- DRG-314 review finding (b3): reserved system tag pattern ------------------------------------------

    @ParameterizedTest(name = "admin tagging {0} is 400 RESERVED_TAG")
    @ValueSource(strings = {"v7", "v07", "v0"})
    void reservedSystemTagIs400(String tag) throws Exception {
        asCaller(TAGS, admin(TENANT_A), "{\"tag\":\"" + tag + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("RESERVED_TAG"));
        verify(TAG_ROWS, never()).save(any());
    }

    @ParameterizedTest(name = "admin tagging {0} is allowed")
    @ValueSource(strings = {"v7a", "V7", "v"})
    void nearMissesOfTheReservedPatternAreCreated(String tag) throws Exception {
        asCaller(TAGS, admin(TENANT_A), "{\"tag\":\"" + tag + "\"}").andExpect(status().isCreated());
        verify(TAG_ROWS).save(any(ModelVersionTag.class));
    }

    @Test
    void reservedTagDoesNotWeakenTheRoleAndTenantPaths() throws Exception {
        String body = "{\"tag\":\"v7\"}";
        // role first: a non-Admin never reaches the tag check or any lookup
        asCaller(TAGS, user(TENANT_A, "CPQ.User"), body).andExpect(status().isForbidden());
        asCaller(TAGS, user(TENANT_B, "CPQ.User"), body).andExpect(status().isForbidden());
        verifyNoInteractions(VERSIONS, TAG_ROWS, OUTBOX);
        // tenant second: an Admin of another tenant gets the 404 for the foreign id, never a 400
        asCaller(TAGS, admin(TENANT_B), body).andExpect(status().isNotFound());
        verify(TAG_ROWS, never()).save(any());
    }

    // ---- validation -------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "invalid tag body {0} is 422")
    @ValueSource(strings = {"{\"tag\":\"\"}", "{}", "{\"tag\":\"has space\"}", "{\"tag\":\"a/b\"}"})
    void invalidTagIs422(String body) throws Exception {
        asCaller(TAGS, admin(TENANT_A), body).andExpect(status().isUnprocessableContent());
        verify(TAG_ROWS, never()).save(any());
    }

    @ParameterizedTest(name = "environment {0} is 422")
    @ValueSource(strings = {"{\"environment\":\"sandbox\"}", "{\"environment\":\"Production\"}",
            "{\"environment\":\"\"}", "{}"})
    void unknownEnvironmentIs422(String body) throws Exception {
        asCaller(ACTIVATIONS, admin(TENANT_A), body).andExpect(status().isUnprocessableContent());
        verify(ACTIVATION_ROWS, never()).save(any());
    }

    private ResultActions asCaller(String path, String bearer, String body) throws Exception {
        return mvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private static String admin(String tenant) {
        return user(tenant, "Admin");
    }

    private static String user(String tenant, String role) {
        return TestTokens.user("ada", role).tenant(tenant).bearer();
    }
}
