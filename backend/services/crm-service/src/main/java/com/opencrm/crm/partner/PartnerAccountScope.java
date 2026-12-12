package com.opencrm.crm.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Tenant-scoped customer account & price-list visibility grant for a partner (DRG-496 / BC-16-01).
 */
@Entity
@Table(name = "partner_account_scopes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PartnerAccountScope {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "partner_account_id", nullable = false)
    private UUID partnerAccountId;

    @Column(name = "customer_organization_id", nullable = false)
    private Long customerOrganizationId;

    @Column(name = "price_list_id", length = 128)
    private String priceListId;

    @Column(name = "assigned_by", nullable = false, length = 128)
    private String assignedBy;

    @Column(name = "assigned_at", nullable = false)
    private Instant assignedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
