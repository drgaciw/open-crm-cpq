package com.opencrm.contract.surrender;

import com.opencrm.contract.domain.documents.ActionCode;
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
import java.time.LocalDate;
import java.util.UUID;

/**
 * DRG-574 durable perpetual licence surrender & scheduled entitlement revocation record.
 */
@Entity
@Table(name = "perpetual_licence_surrenders")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PerpetualLicenceSurrender {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "contract_id", nullable = false, updatable = false)
    private UUID contractId;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(name = "source_line_id", nullable = false, updatable = false)
    private UUID sourceLineId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_code", nullable = false, length = 32, updatable = false)
    private ActionCode actionCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "termination_disposition", nullable = false, length = 32, updatable = false)
    private TerminationDisposition terminationDisposition;

    @Column(name = "entitlement_end_date", nullable = false, updatable = false)
    private LocalDate entitlementEndDate;

    @Column(name = "converted_from_line_ids", columnDefinition = "text")
    private String convertedFromLineIds;

    @Enumerated(EnumType.STRING)
    @Column(name = "commitment_status", nullable = false, length = 32)
    private SurrenderCommitmentStatus commitmentStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "revoke_status", nullable = false, length = 32)
    private RevokeScheduleStatus revokeStatus;

    @Column(name = "not_before", nullable = false, updatable = false)
    private LocalDate notBefore;

    @Column(name = "replacement_confirmed", nullable = false)
    private boolean replacementConfirmed;

    @Column(name = "revocation_evidence_ref", length = 255)
    private String revocationEvidenceRef;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoked_by", length = 255)
    private String revokedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 255, updatable = false)
    private String createdBy;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "updated_by", length = 255)
    private String updatedBy;

    @Version
    @Column(name = "version", nullable = false)
    private Integer version;
}
