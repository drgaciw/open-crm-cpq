package com.opencrm.product.eligibility;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-422 (V1_17) tenant-scoped catalog eligibility rule per offer, account, segment, region,
 * selling channel, commercial intent, and catalog release.
 */
@Entity
@Table(name = "scoped_eligibility_rules")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ScopedEligibilityRule extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -3751649999588187390L;

    @Column(name = "tenant_id", nullable = false, length = 128, updatable = false)
    private String tenantId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "account_id", length = 128)
    private String accountId;

    @Column(name = "segment", length = 64)
    private String segment;

    @Column(name = "region", length = 64)
    private String region;

    @Column(name = "selling_channel", length = 64)
    private String sellingChannel;

    @Column(name = "intent", length = 32)
    private String intent;

    @Column(name = "release_version", length = 64)
    private String releaseVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "verdict", nullable = false, length = 16)
    private EligibilityVerdict verdict;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(name = "policy_version", nullable = false)
    @Builder.Default
    private int policyVersion = 1;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @PrePersist
    @Override
    protected void onCreate() {
        super.onCreate();
        if (getCreatedAt() == null) {
            setCreatedAt(Instant.now());
        }
    }
}
