package com.opencrm.contract.renewalsettings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * DRG-596 append-only audit row for changes to {@link ContractRenewalSettings}.
 * Immutability is enforced at the database level by {@code trg_contract_renewal_settings_audit_immutable}
 * raising SQLSTATE 42501 on any UPDATE or DELETE.
 */
@Entity
@Table(name = "contract_renewal_settings_audit")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ContractRenewalSettingsAudit {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "contract_id", nullable = false, updatable = false)
    private UUID contractId;

    @Column(name = "event_type", nullable = false, length = 32, updatable = false)
    private String eventType;

    @Column(name = "actor_id", nullable = false, length = 128, updatable = false)
    private String actorId;

    @Column(name = "previous_state_json", columnDefinition = "text", updatable = false)
    private String previousStateJson;

    @Column(name = "new_state_json", columnDefinition = "text", updatable = false)
    private String newStateJson;

    @Column(name = "reason", columnDefinition = "text", updatable = false)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void assignDefaults() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
