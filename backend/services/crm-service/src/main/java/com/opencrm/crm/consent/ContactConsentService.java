package com.opencrm.crm.consent;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ConsentRecordedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.api.ContactConsentPort;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.fact.FactTenantResolver;
import com.opencrm.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * RecordConsent and RevokeConsent on a contact (DRG-308 / BC-19-04).
 * <ul>
 *   <li>Each decision appends one {@code contact_consent} row with purpose, source, actor and the server time.</li>
 *   <li>Revocation is a new REVOKED row in the same transaction as its ConsentRecorded outbox row, so
 *       {@link #isGranted} answers false from the moment it commits.</li>
 *   <li>Record, revoke and history re-check the verified JWT {@code tid} (as the fact ledger does), so a direct
 *       service call cannot act for another tenant. Contacts have no tenant column yet (DRG-306 / ADR-036), so a
 *       tenant sees and revokes only its own consent rows.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class ContactConsentService implements ContactConsentPort {

    private final ContactRepository contactRepository;
    private final ContactConsentRepository consentRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final CurrentActor currentActor;
    private final Clock clock;

    @Transactional
    public ConsentResponse record(long contactId, String requestedTenant, RecordConsentRequest request) {
        String tenant = FactTenantResolver.requireTenant(requestedTenant);
        String purpose = ConsentKeys.purpose(request.purpose());
        String source = ConsentKeys.source(request.source());
        Contact contact = requireContact(contactId);
        return append(contact, tenant, purpose, ConsentStatus.GRANTED, source);
    }

    @Transactional
    public ConsentResponse revoke(long contactId, String purpose, String requestedTenant,
                                  RevokeConsentRequest request) {
        String tenant = FactTenantResolver.requireTenant(requestedTenant);
        String key = ConsentKeys.purpose(purpose);
        String source = ConsentKeys.source(request.source());
        Contact contact = requireContact(contactId);
        ContactConsent current = consentRepository
                .findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(tenant, contactId, key)
                .orElseThrow(() -> new ResourceNotFoundException("Consent", key));
        if (current.getStatus() != ConsentStatus.GRANTED) {
            throw new BusinessException("Consent for " + key + " is not granted", HttpStatus.CONFLICT,
                    "CONSENT_NOT_GRANTED");
        }
        return append(contact, tenant, key, ConsentStatus.REVOKED, source);
    }

    @Transactional(readOnly = true)
    public List<ConsentResponse> history(long contactId, String requestedTenant) {
        String tenant = FactTenantResolver.requireTenant(requestedTenant);
        requireContact(contactId);
        return consentRepository.findByTenantIdAndContactIdOrderByIdDesc(tenant, contactId).stream()
                .map(ConsentResponse::of)
                .toList();
    }

    /**
     * Whether the newest decision for this tenant, contact and purpose is GRANTED. No row means no consent.
     * In-process read for gating marketing or profiling work; the caller supplies the tenant it acts for.
     */
    @Transactional(readOnly = true)
    public boolean isGranted(long contactId, String purpose, String tenant) {
        return consentRepository
                .findFirstByTenantIdAndContactIdAndPurposeOrderByIdDesc(tenant, contactId, ConsentKeys.purpose(purpose))
                .map(consent -> consent.getStatus() == ConsentStatus.GRANTED)
                .orElse(false);
    }

    private ConsentResponse append(Contact contact, String tenant, String purpose, ConsentStatus status,
                                   String source) {
        ContactConsent consent = new ContactConsent();
        consent.setUuid(UUID.randomUUID().toString());
        consent.setTenantId(tenant);
        consent.setContactId(contact.getId());
        consent.setPurpose(purpose);
        consent.setStatus(status);
        consent.setSource(source);
        consent.setPrincipal(currentActor.id());
        consent.setOccurredAt(clock.instant());
        ContactConsent saved = consentRepository.save(consent);
        publishConsentRecorded(saved, contact.getUuid());
        return ConsentResponse.of(saved);
    }

    /** The only publish site of {@link EventContractRegistry#CONSENT_RECORDED_V1}. Ids only: no name or email. */
    private void publishConsentRecorded(ContactConsent consent, String contactUuid) {
        outboxEventPublisher.publish(
                "Contact",
                contactUuid,
                EventContractRegistry.CONSENT_RECORDED_V1,
                new ConsentRecordedEvent(
                        consent.getUuid(),
                        contactUuid,
                        consent.getTenantId(),
                        consent.getPurpose(),
                        consent.getStatus().name(),
                        consent.getSource(),
                        consent.getOccurredAt()));
    }

    private Contact requireContact(long contactId) {
        Contact contact = contactRepository.findById(contactId)
                .orElseThrow(() -> new ResourceNotFoundException("Contact", contactId));
        if (contact.isDeleted()) {
            throw new ResourceNotFoundException("Contact", contactId);
        }
        return contact;
    }
}
