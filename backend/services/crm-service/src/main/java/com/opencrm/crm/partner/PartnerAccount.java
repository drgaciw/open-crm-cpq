package com.opencrm.crm.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Tenant-scoped channel partner account entity (DRG-496 / BC-16-01).
 */
@Entity
@Table(name = "partner_accounts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PartnerAccount {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(name = "partner_name", nullable = false, length = 255)
    private String partnerName;

    @Column(name = "tier", nullable = false, length = 64)
    private String tier;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PartnerStatus status;

    @Column(name = "assigned_pricebook_id", length = 128)
    private String assignedPricebookId;

    @Column(name = "partner_role", nullable = false, length = 64)
    private String partnerRole;

    @Column(name = "onboarded_by", nullable = false, length = 128)
    private String onboardedBy;

    @Column(name = "onboarded_at", nullable = false)
    private Instant onboardedAt;

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
