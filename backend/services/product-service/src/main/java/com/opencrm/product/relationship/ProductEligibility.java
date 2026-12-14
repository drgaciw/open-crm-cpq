package com.opencrm.product.relationship;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-576 effective-dated lifecycle eligibility rule per SKU and {@link LifecycleAction}.
 */
@Entity
@Table(name = "product_eligibility")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ProductEligibility extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -7578743165377228700L;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "sku", nullable = false, length = 128, updatable = false)
    private String sku;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_action", nullable = false, length = 32, updatable = false)
    private LifecycleAction lifecycleAction;

    @Column(name = "eligible", nullable = false)
    private boolean eligible;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to", updatable = false)
    private LocalDate effectiveTo;

    @Column(name = "refusal_reason", length = 64)
    private String refusalReason;

    @Column(name = "catalog_version", length = 64, updatable = false)
    private String catalogVersion;

    @PrePersist
    @Override
    protected void onCreate() {
        super.onCreate();
        if (getCreatedAt() == null) {
            setCreatedAt(Instant.now());
        }
    }
}
