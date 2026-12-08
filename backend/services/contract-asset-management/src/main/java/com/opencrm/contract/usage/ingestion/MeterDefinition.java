package com.opencrm.contract.usage.ingestion;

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

import java.time.Instant;
import java.util.UUID;

/**
 * Tenant-scoped capacity/usage meter definition (DRG-557).
 */
@Entity
@Table(name = "meter_definitions")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MeterDefinition {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "metric_code", nullable = false, updatable = false, length = 100)
    private String metricCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "metric_category", nullable = false, updatable = false, length = 32)
    private MeterCategory metricCategory;

    @Column(name = "display_name", nullable = false, length = 200)
    private String displayName;

    @Column(name = "unit_of_measure", nullable = false, length = 64)
    private String unitOfMeasure;

    @Column(name = "late_arrival_grace_hours", nullable = false)
    @Builder.Default
    private int lateArrivalGraceHours = 24;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false, length = 255)
    private String createdBy;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "updated_by", length = 255)
    private String updatedBy;

    @Version
    @Column(name = "version", nullable = false)
    private int version;
}
