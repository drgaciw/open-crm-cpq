package com.opencrm.product.launchreadiness;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * DRG-1064 (N2.1..N2.2): Append-only evidence entry bound to {@code (tenant, releaseId, releaseDigest, market, channel, locale)}.
 * Protected by PostgreSQL {@code 42501} trigger {@code trg_launch_readiness_check_evidence_immutable}.
 */
@Entity
@Table(name = "launch_readiness_check_evidence")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LaunchReadinessCheckEvidence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "uuid", nullable = false, unique = true, length = 36)
    private String uuid;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "release_id", nullable = false, length = 64)
    private String releaseId;

    @Column(name = "release_digest", nullable = false, length = 128)
    private String releaseDigest;

    @Column(name = "target_sku", nullable = false, length = 100)
    private String targetSku;

    @Column(name = "market", nullable = false, length = 64)
    private String market;

    @Column(name = "channel", nullable = false, length = 64)
    private String channel;

    @Column(name = "locale", nullable = false, length = 32)
    private String locale;

    @Column(name = "check_category", nullable = false, length = 64)
    private String checkCategory;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ReadinessCheckStatus status;

    @Column(name = "owner_id", nullable = false, length = 128)
    private String ownerId;

    @Column(name = "evidence_link", length = 512)
    private String evidenceLink;

    @Column(name = "justification", columnDefinition = "TEXT")
    private String justification;

    @Column(name = "recorded_by", nullable = false, length = 128)
    private String recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;
}
