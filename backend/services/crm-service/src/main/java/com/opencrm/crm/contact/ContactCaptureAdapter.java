package com.opencrm.crm.contact;

import com.opencrm.crm.api.ContactCapturePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Adapter in {@code ACCOUNTS} delegating auto-captured contact creation (DRG-522) to
 * {@link ContactService} so suppression checks, uniqueness validation, and domain events run
 * through the canonical intake path.
 */
@Component
@RequiredArgsConstructor
class ContactCaptureAdapter implements ContactCapturePort {

    private final ContactService contactService;

    @Override
    public long createCapturedContact(
            String firstName,
            String lastName,
            String email,
            Long organizationId,
            String ownerId) {
        ContactDto created = contactService.create(ContactCreateRequest.builder()
                .firstName(firstName)
                .lastName(lastName)
                .email(email)
                .organizationId(organizationId)
                .ownerId(ownerId)
                .build());
        return created.getId();
    }
}
