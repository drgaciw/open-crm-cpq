package com.opencrm.crm.consent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * One consent decision for a contact and purpose (DRG-308 / BC-19-04). Append-only: every column is
 * {@code updatable = false}, {@link ContactConsentRepository} has no delete, and V24's trigger rejects UPDATE and
 * DELETE in the database. The newest row per tenant, contact and purpose is the current state.
 */
@Entity
@Table(name = "contact_consent")
@Getter
@Setter
@NoArgsConstructor
public class ContactConsent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", updatable = false)
    private Long id;

    @Column(name = "uuid", nullable = false, updatable = false, length = 36)
    private String uuid;

    @Column(name = "tenant_id", nullable = false, updatable = false, length = 128)
    private String tenantId;

    @Column(name = "contact_id", nullable = false, updatable = false)
    private Long contactId;

    @Column(name = "purpose", nullable = false, updatable = false, length = 64)
    private String purpose;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, updatable = false, length = 16)
    private ConsentStatus status;

    @Column(name = "source", nullable = false, updatable = false, length = 100)
    private String source;

    @Column(name = "principal", nullable = false, updatable = false)
    private String principal;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "recorded_at", nullable = false, updatable = false, insertable = false)
    private Instant recordedAt;
}
