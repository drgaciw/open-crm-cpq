package com.opencrm.contract.renewalsettings;

import com.opencrm.contract.domain.documents.DocumentAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.util.UUID;

/**
 * DRG-596 per-contract renewal automation settings. All automation flags default OFF
 * ({@code autoRenewEnabled=false}, {@code autoKickoffEnabled=false}) with lead window 90 days
 * and optional {@code noticePeriodDays} override.
 */
@Entity
@Table(name = "contract_renewal_settings", uniqueConstraints = @UniqueConstraint(
        name = "uq_contract_renewal_settings_contract", columnNames = {"tenant_id", "contract_id"}))
@Getter
@Setter
@NoArgsConstructor
@SuperBuilder
public class ContractRenewalSettings extends DocumentAuditedEntity {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "contract_id", nullable = false)
    private UUID contractId;

    @Column(name = "auto_renew_enabled", nullable = false)
    @Builder.Default
    private boolean autoRenewEnabled = false;

    @Column(name = "auto_kickoff_enabled", nullable = false)
    @Builder.Default
    private boolean autoKickoffEnabled = false;

    @Column(name = "auto_kickoff_lead_days", nullable = false)
    @Builder.Default
    private int autoKickoffLeadDays = 90;

    @Column(name = "notice_period_days")
    private Integer noticePeriodDays;

    @PrePersist
    void assignId() {
        if (id == null) {
            id = UUID.randomUUID();
        }
    }
}
