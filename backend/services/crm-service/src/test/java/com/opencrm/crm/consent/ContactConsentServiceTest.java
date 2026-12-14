package com.opencrm.crm.consent;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ConsentRecordedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-308 / BC-19-04: RecordConsent and RevokeConsent on a contact. Fixture data only.
 */
@ExtendWith(MockitoExtension.class)
class ContactConsentServiceTest {

    private static final String TENANT_A = "fixture-tenant-a";
    private static final String TENANT_B = "fixture-tenant-b";
    private static final Instant NOW = Instant.parse("2026-12-01T10:15:30Z");

    @Mock
    private ContactRepository contactRepository;
    @Mock
    private ContactConsentRepository consentRepository;
    @Mock
    private OutboxEventPublisher outboxEventPublisher;
    @Mock
    private CurrentActor currentActor;

    private ContactConsentService service;

    @BeforeEach
    void setUp() {
        service = new ContactConsentService(contactRepository, consentRepository, outboxEventPublisher, currentActor,
                Clock.fixed(NOW, ZoneOffset.UTC));
        signIn(TENANT_A);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("C17: a direct service call for another tenant than the token tid is refused before any read")
    void directCallForForeignTenantIsRefused() {
        assertThatThrownBy(() -> service.history(7L, TENANT_B))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("TENANT_MISMATCH"));
        assertThatThrownBy(() -> service.revoke(7L, "marketing_email", TENANT_B, revokeRequest("unsubscribe_link")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("TENANT_MISMATCH"));
        verify(consentRepository, never()).findByTenantIdAndContactIdOrderByIdDesc(any(), any());
        verify(consentRepository, never()).save(any());
    }

    @Test
    @DisplayName("AC1/AC3: RecordConsent stores purpose, timestamp and source and emits ConsentRecorded")
    void recordStoresPurposeTimestampSourceAndEmits() {
        Contact contact = contact(7L);
        when(contactRepository.findById(7L)).thenReturn(Optional.of(contact));
        when(currentActor.id()).thenReturn("oid-fixture-user");
        when(consentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ConsentResponse response = service.record(7L, TENANT_A, recordRequest("marketing_email", "web_form"));

        ArgumentCaptor<ContactConsent> saved = ArgumentCaptor.forClass(ContactConsent.class);
        verify(consentRepository).save(saved.capture());
        ContactConsent row = saved.getValue();
        assertThat(row.getTenantId()).isEqualTo(TENANT_A);
        assertThat(row.getContactId()).isEqualTo(7L);
        assertThat(row.getPurpose()).isEqualTo("marketing_email");
        assertThat(row.getSource()).isEqualTo("web_form");
        assertThat(row.getStatus()).isEqualTo(ConsentStatus.GRANTED);
        assertThat(row.getOccurredAt()).isEqualTo(NOW);
        assertThat(row.getPrincipal()).isEqualTo("oid-fixture-user");
        assertThat(row.getUuid()).isNotBlank();
        ConsentRecordedEvent event = publishedEvent(contact.getUuid());
        assertThat(event.getConsentId()).isEqualTo(row.getUuid());
        assertThat(event.getContactId()).isEqualTo(contact.getUuid());
        assertThat(event.getTenantId()).isEqualTo(TENANT_A);
        assertThat(event.getPurpose()).isEqualTo("marketing_email");
        assertThat(event.getStatus()).isEqualTo("GRANTED");
        assertThat(event.getSource()).isEqualTo("web_form");
        assertThat(event.getOccurredAt()).isEqualTo(NOW);

        assertThat(response.purpose()).isEqualTo("marketing_email");
        assertThat(response.status()).isEqualTo(ConsentStatus.GRANTED);
        assertThat(response.source()).isEqualTo("web_form");
        assertThat(response.occurredAt()).isEqualTo(NOW);
        assertThat(response.recordedBy()).isEqualTo("oid-fixture-user");
    }

    @Test
    @DisplayName("Purpose is normalised to a lower-case key")
    void purposeIsNormalised() {
        when(contactRepository.findById(7L)).thenReturn(Optional.of(contact(7L)));
        when(currentActor.id()).thenReturn("oid-fixture-user");
        when(consentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ConsentResponse response = service.record(7L, TENANT_A, recordRequest("  Marketing_Email ", " web_form "));

        assertThat(response.purpose()).isEqualTo("marketing_email");
        assertThat(response.source()).isEqualTo("web_form");
    }

    @Test
    @DisplayName("A missing or deleted contact is 404 and nothing is written")
    void unknownContactIsNotFound() {
        when(contactRepository.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.record(9L, TENANT_A, recordRequest("marketing_email", "web_form")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(consentRepository, never()).save(any());
        verify(outboxEventPublisher, never()).publish(any(), any(), any(), any());

        Contact deleted = contact(10L);
        deleted.setDeleted(true);
        when(contactRepository.findById(10L)).thenReturn(Optional.of(deleted));
        assertThatThrownBy(() -> service.record(10L, TENANT_A, recordRequest("marketing_email", "web_form")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("AC2: RevokeConsent appends a REVOKED row and emits ConsentRecorded with status REVOKED")
    void revokeAppendsRevokedRowAndEmits() {
        Contact contact = contact(7L);
        when(contactRepository.findById(7L)).thenReturn(Optional.of(contact));
        when(currentActor.id()).thenReturn("oid-fixture-user");
        when(consentRepository.findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(TENANT_A, 7L, "marketing_email"))
                .thenReturn(Optional.of(row(TENANT_A, 7L, "marketing_email", ConsentStatus.GRANTED)));
        when(consentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ConsentResponse response = service.revoke(7L, "marketing_email", TENANT_A, revokeRequest("unsubscribe_link"));

        ArgumentCaptor<ContactConsent> saved = ArgumentCaptor.forClass(ContactConsent.class);
        verify(consentRepository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ConsentStatus.REVOKED);
        assertThat(saved.getValue().getSource()).isEqualTo("unsubscribe_link");
        assertThat(saved.getValue().getOccurredAt()).isEqualTo(NOW);
        assertThat(saved.getValue().getPrincipal()).isEqualTo("oid-fixture-user");
        ConsentRecordedEvent event = publishedEvent(contact.getUuid());
        assertThat(event.getStatus()).isEqualTo("REVOKED");
        assertThat(event.getSource()).isEqualTo("unsubscribe_link");
        assertThat(response.status()).isEqualTo(ConsentStatus.REVOKED);
    }

    @Test
    @DisplayName("AC2: revoking a purpose that was never granted in this tenant is 404")
    void revokeWithoutGrantInTenantIsNotFound() {
        signIn(TENANT_B);
        when(contactRepository.findById(7L)).thenReturn(Optional.of(contact(7L)));
        when(consentRepository.findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(TENANT_B, 7L, "marketing_email"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.revoke(7L, "marketing_email", TENANT_B, revokeRequest("unsubscribe_link")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(consentRepository, never()).save(any());
        verify(outboxEventPublisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("AC2: revoking an already revoked purpose is 409 CONSENT_NOT_GRANTED")
    void revokeTwiceIsConflict() {
        when(contactRepository.findById(7L)).thenReturn(Optional.of(contact(7L)));
        when(consentRepository.findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(TENANT_A, 7L, "marketing_email"))
                .thenReturn(Optional.of(row(TENANT_A, 7L, "marketing_email", ConsentStatus.REVOKED)));

        assertThatThrownBy(() -> service.revoke(7L, "marketing_email", TENANT_A, revokeRequest("unsubscribe_link")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("CONSENT_NOT_GRANTED");
                });
        verify(consentRepository, never()).save(any());
    }

    @Test
    @DisplayName("AC2: isGranted follows the latest row, so a revoke takes effect at once")
    void isGrantedFollowsLatestRow() {
        when(consentRepository.findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(TENANT_A, 7L, "marketing_email"))
                .thenReturn(Optional.of(row(TENANT_A, 7L, "marketing_email", ConsentStatus.GRANTED)))
                .thenReturn(Optional.of(row(TENANT_A, 7L, "marketing_email", ConsentStatus.REVOKED)));

        assertThat(service.isGranted(7L, "marketing_email", TENANT_A)).isTrue();
        assertThat(service.isGranted(7L, "marketing_email", TENANT_A)).isFalse();
    }

    @Test
    @DisplayName("No consent row means no consent")
    void noRowMeansNotGranted() {
        when(consentRepository.findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(TENANT_A, 7L, "profiling"))
                .thenReturn(Optional.empty());

        assertThat(service.isGranted(7L, "profiling", TENANT_A)).isFalse();
    }

    @Test
    @DisplayName("History reads only the caller tenant's rows")
    void historyIsTenantScoped() {
        when(contactRepository.findById(7L)).thenReturn(Optional.of(contact(7L)));
        when(consentRepository.findByTenantIdAndContactIdOrderByIdDesc(TENANT_A, 7L))
                .thenReturn(List.of(row(TENANT_A, 7L, "marketing_email", ConsentStatus.REVOKED),
                        row(TENANT_A, 7L, "marketing_email", ConsentStatus.GRANTED)));

        assertThat(service.history(7L, TENANT_A))
                .extracting(consentResponse -> consentResponse.status())
                .containsExactly(ConsentStatus.REVOKED, ConsentStatus.GRANTED);
        verify(consentRepository, never()).findByTenantIdAndContactIdOrderByIdDesc(TENANT_B, 7L);
    }

    private ConsentRecordedEvent publishedEvent(String contactUuid) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outboxEventPublisher).publish(eq("Contact"), eq(contactUuid),
                eq(EventContractRegistry.CONSENT_RECORDED_V1), payload.capture());
        return (ConsentRecordedEvent) payload.getValue();
    }

    private static void signIn(String tenant) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject("oid-fixture-user")
                .claim("tid", tenant)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    private static Contact contact(long id) {
        Contact contact = new Contact();
        contact.setId(id);
        contact.setUuid("00000000-0000-0000-0000-00000000000" + (id % 10));
        contact.setFirstName("Fixture");
        contact.setLastName("Person");
        return contact;
    }

    private static ContactConsent row(String tenant, long contactId, String purpose, ConsentStatus status) {
        ContactConsent row = new ContactConsent();
        row.setUuid("11111111-1111-1111-1111-111111111111");
        row.setTenantId(tenant);
        row.setContactId(contactId);
        row.setPurpose(purpose);
        row.setStatus(status);
        row.setSource("web_form");
        row.setOccurredAt(NOW.minusSeconds(60));
        row.setPrincipal("oid-fixture-user");
        return row;
    }

    private static RecordConsentRequest recordRequest(String purpose, String source) {
        return new RecordConsentRequest(purpose, source);
    }

    private static RevokeConsentRequest revokeRequest(String source) {
        return new RevokeConsentRequest(source);
    }
}
