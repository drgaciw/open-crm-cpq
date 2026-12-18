package com.opencrm.contract.signature;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.signature.acl.EnvelopeStatusSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-959 (AC-3) on real PostgreSQL with two tenants: envelope send stamps the token tenant; get and void are scoped
 * to it. Another tenant's envelope and an envelope without a tenant answer 404 like a missing one, and nothing is
 * voided; a token without {@code tid} is 403 {@code TENANT_REQUIRED}; with no token the calls are not scoped. The
 * provider webhook path (service token, no user tenant) still loads and completes an envelope of any tenant. Access
 * is by role and tenant only: no account scoping.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test", "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false", "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class SignatureEnvelopeTenantScopeIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired SignatureEnvelopeController api;
    @Autowired SignatureCoordinationService coordination;
    @Autowired SignatureEnvelopeRepository envelopes;

    private final UUID tenantA = UUID.randomUUID();
    private final UUID tenantB = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static final String SEND = """
            {"aggregateType":"ContractDocument","aggregateId":"doc-1","documentTitle":"MSA",
             "signers":[{"signerRef":"s-1","name":"Ada","email":"ada@example.com"}]}""";

    @Test
    void sendStampsTheCallersTenantAndTheOwnerCanGetAndVoid() {
        signIn(tenantA.toString(), "ROLE_CPQ_USER");
        String id = api.sendForSignature(request()).getData().getEnvelopeId();

        assertThat(envelopes.findByUuid(id).orElseThrow().getTenantId()).isEqualTo(tenantA);
        assertThat(api.getEnvelopeStatus(id).getData().getEnvelopeId()).isEqualTo(id);

        signIn(tenantA.toString(), "ROLE_DEAL_DESK");
        assertThat(api.voidEnvelope(id, new VoidEnvelopeRequest("superseded")).getData().getStatus())
                .isEqualTo(SignatureEnvelopeStatus.VOIDED);
    }

    @Test
    void anotherTenantAndAnUntenantedRowAreNotFoundAndNothingIsVoided() {
        String theirs = seed(tenantB);
        String untenanted = seed(null);
        signIn(tenantA.toString(), "ROLE_DEAL_DESK");

        for (String hidden : List.of(theirs, untenanted)) {
            assertNotFound(() -> api.getEnvelopeStatus(hidden));
            assertNotFound(() -> api.voidEnvelope(hidden, new VoidEnvelopeRequest("x")));
            assertThat(envelopes.findByUuid(hidden).orElseThrow().getStatus()).isEqualTo(SignatureEnvelopeStatus.SENT);
        }
    }

    @Test
    void aTokenWithoutTenantIsRefusedOnEveryRoute() {
        String any = seed(tenantA);
        for (String tid : new String[] {null, "", "not-a-guid"}) {
            signIn(tid, "ROLE_ADMIN");
            for (Executable call : new Executable[] {
                    () -> api.sendForSignature(request()),
                    () -> api.getEnvelopeStatus(any),
                    () -> api.voidEnvelope(any, new VoidEnvelopeRequest("x"))}) {
                assertThatThrownBy(call::execute).isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED"));
            }
        }
        assertThat(envelopes.findByUuid(any).orElseThrow().getStatus()).isEqualTo(SignatureEnvelopeStatus.SENT);
    }

    @Test
    void withoutATokenTheCallsAreNotScoped() {
        // Completed rows are returned as stored; the stub provider does not know seeded refs.
        String theirs = seed(tenantB, SignatureEnvelopeStatus.COMPLETED);
        String untenanted = seed(null, SignatureEnvelopeStatus.COMPLETED);

        assertThat(api.getEnvelopeStatus(theirs).getData().getEnvelopeId()).isEqualTo(theirs);
        assertThat(api.getEnvelopeStatus(untenanted).getData().getEnvelopeId()).isEqualTo(untenanted);
        assertThat(envelopes.findByUuid(api.sendForSignature(request()).getData().getEnvelopeId()).orElseThrow().getTenantId())
                .isNull();
    }

    /** The webhook runs as a service token with no user tenant: it must still find the envelope by id. */
    @Test
    void theProviderWebhookStillCompletesAnEnvelopeOfAnyTenant() {
        String theirs = seed(tenantB);
        String untenanted = seed(null);
        signInService("ROLE_INTERNAL_INVOKE");

        for (String id : List.of(theirs, untenanted)) {
            SignatureEnvelope done = coordination.handleProviderWebhook(id,
                    new EnvelopeStatusSnapshot("evt-" + id, SignatureEnvelopeStatus.COMPLETED, List.of()));
            assertThat(done.getStatus()).isEqualTo(SignatureEnvelopeStatus.COMPLETED);
            assertThat(envelopes.findByUuid(id).orElseThrow().getStatus()).isEqualTo(SignatureEnvelopeStatus.COMPLETED);
        }
    }

    @Test
    void aHiddenEnvelopeAnswers404OverHttpAndNoTenantAnswers403() throws Exception {
        String theirs = seed(tenantB);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new GlobalExceptionHandler()).build();

        signIn(tenantA.toString(), "ROLE_CPQ_USER");
        mvc.perform(get("/api/v1/signature-envelopes/{id}", theirs)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/signature-envelopes/{id}/void", theirs).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"x\"}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/signature-envelopes/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        signIn(null, "ROLE_CPQ_USER");
        mvc.perform(get("/api/v1/signature-envelopes/{id}", theirs)).andExpect(status().isForbidden());
    }

    private SendForSignatureRequest request() {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(SEND, SendForSignatureRequest.class);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** A SENT envelope owned by {@code tenant} (null: a row from before the tenant column). */
    private String seed(UUID tenant) {
        return seed(tenant, SignatureEnvelopeStatus.SENT);
    }

    private String seed(UUID tenant, SignatureEnvelopeStatus status) {
        SignatureEnvelope row = envelopes.saveAndFlush(SignatureEnvelope.builder().aggregateType("ContractDocument")
                .aggregateId("doc-" + UUID.randomUUID()).status(status)
                .providerEnvelopeRef("stub-" + UUID.randomUUID()).tenantId(tenant).build());
        return row.getUuid();
    }

    private static void assertNotFound(Executable call) {
        assertThatThrownBy(call::execute).isInstanceOf(ResourceNotFoundException.class);
    }

    private static void signIn(String tid, String authority) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").subject("user").claim("oid", "user")
                .claim("scp", "access_as_user");
        if (tid != null) {
            jwt.claim("tid", tid);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority(authority))));
    }

    private static void signInService(String authority) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("svc").claim("oid", "svc")
                .claim("idtyp", "app").claim("azp", "signature-provider").build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(authority))));
    }
}
