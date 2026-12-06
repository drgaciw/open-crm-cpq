package com.opencrm.contract.signature;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.signature.acl.ESignatureProviderAdapter;
import com.opencrm.contract.signature.acl.EnvelopeHandle;
import com.opencrm.contract.signature.acl.EnvelopeStatusSnapshot;
import com.opencrm.contract.signature.acl.SignatureRequest;
import com.opencrm.contract.signature.acl.SignerRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-959 (AC-3): send stamps the caller's tenant; get and void only see the caller's own envelopes. Another tenant's
 * envelope and an envelope without a tenant answer exactly like a missing one and reach neither the provider nor the
 * database write. A call with no tenant (no token) is unscoped, and the provider webhook, which has no user tenant,
 * still loads the envelope by id.
 */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SignatureEnvelopeTenantScopeTest {

    private final UUID tenantA = UUID.randomUUID();
    private final UUID tenantB = UUID.randomUUID();

    @Mock private SignatureEnvelopeRepository envelopes;
    @Mock private SignatureEnvelopeEventRepository events;
    @Mock private ESignatureProviderAdapter provider;
    @Mock private SignatureEventPublisher publisher;

    private SignatureCoordinationService service;

    @BeforeEach
    void setUp() {
        service = new SignatureCoordinationService(envelopes, events, provider, publisher);
        when(envelopes.save(any(SignatureEnvelope.class))).thenAnswer(call -> call.getArgument(0));
        when(events.saveAndFlush(any(SignatureEnvelopeEvent.class))).thenAnswer(call -> call.getArgument(0));
        when(provider.getEnvelopeStatus(anyString())).thenAnswer(call -> new EnvelopeStatusSnapshot(
                "poll-" + call.getArgument(0), SignatureEnvelopeStatus.SENT, List.of()));
    }

    private SignatureEnvelope stored(String uuid, UUID tenant) {
        SignatureEnvelope envelope = SignatureEnvelope.builder().aggregateType("ContractDocument").aggregateId("doc-1")
                .status(SignatureEnvelopeStatus.SENT).providerEnvelopeRef("stub-" + uuid).tenantId(tenant).build();
        envelope.setId(7L);
        envelope.setUuid(uuid);
        when(envelopes.findByUuid(uuid)).thenReturn(Optional.of(envelope));
        return envelope;
    }

    @Test
    void sendStampsTheCallersTenant() {
        when(provider.sendForSignature(any(SignatureRequest.class))).thenReturn(new EnvelopeHandle("stub-new"));

        service.sendForSignature(tenantA, "ContractDocument", "doc-2", "MSA",
                List.of(new SignerRequest("s-1", "Ada", "ada@example.com")));

        ArgumentCaptor<SignatureEnvelope> saved = ArgumentCaptor.forClass(SignatureEnvelope.class);
        verify(envelopes, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(row -> assertThat(row.getTenantId()).isEqualTo(tenantA));
    }

    @Test
    void anotherTenantsEnvelopeIsNotFoundOnGetAndVoid() {
        stored("env-b", tenantB);

        assertThatThrownBy(() -> service.getEnvelopeStatus(tenantA, "env-b")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.voidEnvelope(tenantA, "env-b", "x")).isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(provider, publisher);
        verify(envelopes, never()).save(any());
    }

    @Test
    void anEnvelopeWithoutATenantIsHiddenFromAScopedCaller() {
        SignatureEnvelope untenanted = stored("env-n", null);

        assertThatThrownBy(() -> service.getEnvelopeStatus(tenantA, "env-n")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.voidEnvelope(tenantA, "env-n", "x")).isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(provider, publisher);
        assertThat(untenanted.getStatus()).isEqualTo(SignatureEnvelopeStatus.SENT);
    }

    @Test
    void aMissingEnvelopeAndAHiddenOneAnswerTheSame() {
        stored("env-b", tenantB);
        when(envelopes.findByUuid("nope")).thenReturn(Optional.empty());

        Throwable missing = org.assertj.core.api.Assertions.catchThrowable(() -> service.getEnvelopeStatus(tenantA, "nope"));
        Throwable hidden = org.assertj.core.api.Assertions.catchThrowable(() -> service.getEnvelopeStatus(tenantA, "env-b"));

        assertThat(hidden).isInstanceOf(missing.getClass());
        assertThat(((ResourceNotFoundException) hidden).getStatus()).isEqualTo(((ResourceNotFoundException) missing).getStatus());
    }

    @Test
    void theOwnTenantCanVoidAndGet() {
        stored("env-a", tenantA);

        assertThat(service.voidEnvelope(tenantA, "env-a", "superseded").getStatus()).isEqualTo(SignatureEnvelopeStatus.VOIDED);
        verify(provider).voidEnvelope(anyString(), anyString());
    }

    @Test
    void withoutATenantTheCallIsNotScoped() {
        stored("env-b", tenantB);
        stored("env-n", null);

        assertThat(service.voidEnvelope(null, "env-b", "dev").getStatus()).isEqualTo(SignatureEnvelopeStatus.VOIDED);
        assertThat(service.getEnvelopeStatus(null, "env-n")).isNotNull();
    }

    /** The provider webhook is a service call with no user tenant: it loads any envelope by id. */
    @Test
    void theProviderWebhookStillCompletesAnEnvelopeOfAnyTenant() {
        for (UUID owner : new UUID[] {tenantA, tenantB, null}) {
            String id = "env-" + owner;
            SignatureEnvelope envelope = stored(id, owner);
            EnvelopeStatusSnapshot snapshot = new EnvelopeStatusSnapshot("evt-" + id,
                    SignatureEnvelopeStatus.COMPLETED, List.of());

            assertThat(service.handleProviderWebhook(id, snapshot).getStatus()).isEqualTo(SignatureEnvelopeStatus.COMPLETED);
            assertThat(envelope.getStatus()).isEqualTo(SignatureEnvelopeStatus.COMPLETED);
        }
    }
}
