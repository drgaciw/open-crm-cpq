package com.opencrm.contract.fulfilment;

import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.LicenseModel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * DRG-578 durable CAM single-writer fulfilment decomposition evidence row ({@code V1_39}).
 */
@Entity
@Table(name = "fulfilment_requests")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FulfillmentRequest {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(name = "unit_no", nullable = false, updatable = false)
    private int unitNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation", nullable = false, length = 32, updatable = false)
    private FulfillmentOperation operation;

    @Enumerated(EnumType.STRING)
    @Column(name = "license_model", nullable = false, length = 32, updatable = false)
    private LicenseModel licenseModel;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_code", nullable = false, length = 32, updatable = false)
    private ActionCode actionCode;

    @Column(name = "compensatable", nullable = false, updatable = false)
    private boolean compensatable;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private FulfillmentRequestStatus status;

    @Column(name = "dependency_order", nullable = false, updatable = false)
    private int dependencyOrder;

    @Column(name = "not_before")
    private LocalDate notBefore;

    @Column(name = "requires_replacement_evidence", nullable = false)
    private boolean requiresReplacementEvidence;

    @Column(name = "blocking_reason", length = 64)
    private String blockingReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 255, updatable = false)
    private String createdBy;

    @PrePersist
    void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
