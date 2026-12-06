package com.opencrm.contract.documents;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ActorType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-958: amendment identity (tenant, caller, actor) is the verified token's, never a header. No token is 401, a
 * token without a GUID tenant is 403 TENANT_REQUIRED. A 500 or a null-pointer escape is a failure of this contract.
 */
class AmendmentControllerIdentityTest {

    private static final String BODY = """
            {"lifecycleChangeId":"11111111-1111-4111-8111-111111111111","lifecycleChangeRevision":1,
            "targetQuoteId":"22222222-2222-4222-8222-222222222222","inputsSnapshotRef":"snap",
            "signaturePolicy":"NOT_REQUIRED","actionDate":"2026-06-01","contractEffectiveDate":"2026-06-01",
            "backdatingReasonCode":null,"currency":"USD","lines":[]}
            """;

    private MockMvc mvc;
    private AmendmentDocumentService documents;

    @BeforeEach
    void controller() {
        documents = mock(AmendmentDocumentService.class);
        when(documents.createForHttp(any(), any(), any())).thenReturn(new AmendmentOutcome(sample(), false));
        mvc = MockMvcBuilders.standaloneSetup(new AmendmentController(documents, mock(AmendmentRevisionService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** DRG-958: forged identity headers change nothing; tenant, caller and actor come from the token. */
    @Test
    void identityComesFromTheTokenAndHeadersAreIgnored() throws Exception {
        UUID tenant = UUID.randomUUID();
        signIn(tenant.toString(), "oid-user-1", false, "ROLE_DEAL_DESK");
        ArgumentCaptor<CommandContext> context = ArgumentCaptor.forClass(CommandContext.class);
        when(documents.createForHttp(any(), any(), context.capture())).thenReturn(new AmendmentOutcome(sample(), false));
        mvc.perform(create().header("X-Tenant-Id", UUID.randomUUID().toString())
                        .header("X-Caller-Id", "forged-caller").header("X-Actor-Id", "forged-actor")
                        .header("X-Actor-Type", "SYSTEM").header("X-Actor-Role", "forged-role"))
                .andExpect(status().isCreated());
        CommandContext seen = context.getValue();
        assertThat(seen.tenantId()).isEqualTo(tenant);
        assertThat(seen.callerId()).isEqualTo("oid-user-1");
        assertThat(seen.actorId()).isEqualTo("oid-user-1");
        assertThat(seen.actorType()).isEqualTo(ActorType.USER);
        assertThat(seen.actorRole()).isEqualTo("ROLE_DEAL_DESK");
    }

    @Test
    void headersAloneAreNotAnIdentity() throws Exception {
        mvc.perform(create().header("X-Tenant-Id", UUID.randomUUID().toString())
                        .header("X-Caller-Id", "caller").header("X-Actor-Id", "seller-1")
                        .header("X-Actor-Type", "USER").header("X-Actor-Role", "seller"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));
        verifyNoInteractions(documents);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "not-a-uuid"})
    void tokenWithoutAGuidTenantIsForbidden(String tid) throws Exception {
        signIn(tid, "oid-user-1", false, "ROLE_DEAL_DESK");
        mvc.perform(create().header("X-Tenant-Id", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
        verifyNoInteractions(documents);
    }

    @Test
    void aServiceTokenIsRecordedAsAServiceActor() throws Exception {
        signIn(UUID.randomUUID().toString(), "quote-client", true, "ROLE_INTERNAL_INVOKE");
        ArgumentCaptor<CommandContext> context = ArgumentCaptor.forClass(CommandContext.class);
        when(documents.createForHttp(any(), any(), context.capture())).thenReturn(new AmendmentOutcome(sample(), false));
        mvc.perform(create()).andExpect(status().isCreated());
        assertThat(context.getValue().actorType()).isEqualTo(ActorType.SERVICE);
        assertThat(context.getValue().actorId()).isEqualTo("service:quote-client");
    }

    @Test
    void anApprovalIsRecordedByAPersonNotAService() throws Exception {
        signIn(UUID.randomUUID().toString(), "quote-client", true, "ROLE_INTERNAL_INVOKE");
        mvc.perform(approval("APPR-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("APPROVER_MUST_BE_A_USER"));
        verifyNoInteractions(documents);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "has space", "x\r\nforged", "<script>"})
    void approvalRefMustBeAReference(String ref) throws Exception {
        signIn(UUID.randomUUID().toString(), "oid-user-1", false, "ROLE_DEAL_DESK");
        mvc.perform(approval(ref))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_REJECTED"));
        verifyNoInteractions(documents);
    }

    @Test
    void aReferenceIsPassedOnTrimmed() throws Exception {
        signIn(UUID.randomUUID().toString(), "oid-user-1", false, "ROLE_DEAL_DESK");
        when(documents.recordApproval(any(), anyInt(), any(), any())).thenReturn(sample());
        mvc.perform(approval(" APPR-1 ")).andExpect(status().isOk());
        verify(documents).recordApproval(any(), eq(1), eq("APPR-1"), any());
    }

    private static MockHttpServletRequestBuilder approval(String ref) {
        String json = ref == null ? "{\"version\":1}"
                : "{\"version\":1,\"approvalRef\":\"" + ref.replace("\r", "\\r").replace("\n", "\\n") + "\"}";
        return post("/api/v1/amendments/{id}:record-approval", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON).header("Idempotency-Key", "key-1")
                .header("X-Correlation-Id", "corr").content(json);
    }

    private static MockHttpServletRequestBuilder create() {
        return post("/api/v1/contracts/{id}/amendments", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "key-1")
                .header("X-Correlation-Id", "corr")
                .content(BODY);
    }

    static void signIn(String tid, String oid, boolean appOnly, String... authorities) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").subject("sub-" + oid).claim("oid", oid);
        if (tid != null) {
            jwt.claim("tid", tid);
        }
        if (appOnly) {
            jwt.claim("idtyp", "app").claim("azp", oid);
        } else {
            jwt.claim("scp", "access_as_user");
        }
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt.build(),
                Stream.of(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    /** DRG-303: the service sees the id the filter resolved (and echoed), never the raw header. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"bad value", "x\r\nforged-log-line"})
    void unsafeOrMissingCorrelationIdIsReplacedByTheResolvedId(String inbound) throws Exception {
        signIn(UUID.randomUUID().toString(), "oid-user-1", false, "ROLE_DEAL_DESK");
        AmendmentDocumentService documents = mock(AmendmentDocumentService.class);
        ArgumentCaptor<CommandContext> context = ArgumentCaptor.forClass(CommandContext.class);
        when(documents.createForHttp(any(), any(), context.capture())).thenReturn(new AmendmentOutcome(sample(), false));
        MockMvc filtered = MockMvcBuilders
                .standaloneSetup(new AmendmentController(documents, mock(AmendmentRevisionService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new CorrelationIdFilter())
                .build();
        var request = post("/api/v1/contracts/{id}/amendments", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "key-1")
                .content(BODY);
        if (inbound != null) {
            request.header(CorrelationIdFilter.HEADER, inbound);
        }

        String echoed = filtered.perform(request).andExpect(status().isCreated())
                .andReturn().getResponse().getHeader(CorrelationIdFilter.HEADER);

        assertThat(echoed).isNotBlank().doesNotContain("forged").doesNotContain(" ");
        assertThat(context.getValue().correlationId()).isEqualTo(echoed);
    }

    /** DRG-303: with the filter turned off, an unsafe or missing header is still a 400, never passed through. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"bad value"})
    void withoutTheFilterAnUnsafeOrMissingCorrelationIdIsBadRequest(String inbound) throws Exception {
        signIn(UUID.randomUUID().toString(), "oid-user-1", false, "ROLE_DEAL_DESK");
        var request = post("/api/v1/contracts/{id}/amendments", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "key-1")
                .content(BODY);
        if (inbound != null) {
            request.header(CorrelationIdFilter.HEADER, inbound);
        }
        mvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_REJECTED"));
    }

    /** DRG-303: the GlobalExceptionHandler's traceId (MDC "traceId") is the request's correlation id. */
    @Test
    void errorBodyCarriesTheCorrelationIdAsTraceId() throws Exception {
        signIn("not-a-uuid", "oid-user-1", false, "ROLE_DEAL_DESK");
        MockMvc filtered = MockMvcBuilders
                .standaloneSetup(new AmendmentController(mock(AmendmentDocumentService.class),
                        mock(AmendmentRevisionService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new CorrelationIdFilter())
                .build();

        filtered.perform(post("/api/v1/contracts/{id}/amendments", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "key-1")
                        .header(CorrelationIdFilter.HEADER, "corr-err-1")
                        .content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.traceId").value("corr-err-1"));
    }

    private static AmendmentView sample() {
        return new AmendmentView(UUID.randomUUID(), UUID.randomUUID(), "P", null, null,
                AmendmentDocumentStatus.DRAFT, 0, null, null, null, null, null, null, null, List.of(), List.of());
    }
}
