package com.opencrm.crm.api;

/**
 * Shared-kernel write port for creating auto-captured or approved contacts from mailbox/calendar
 * ingestion (DRG-522) without breaking module visibility boundaries between {@code ENGAGEMENT}
 * and {@code ACCOUNTS}.
 */
public interface ContactCapturePort {

    /**
     * Creates an active contact through the canonical contact intake pipeline (including suppression
     * enforcement, email uniqueness, organization validation, and domain event publishing).
     *
     * @return the newly created contact ID
     */
    long createCapturedContact(
            String firstName,
            String lastName,
            String email,
            Long organizationId,
            String ownerId
    );
}
