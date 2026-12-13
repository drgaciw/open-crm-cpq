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

import java.math.BigDecimal;
import java.time.Instant;

/**
 * DRG-1064 (N2.1..N2.2): Append-only launch readiness verdict audit entry protected by PostgreSQL {@code 42501}
 * trigger {@code trg_launch_readiness_verdicts_immutable}.
 */
@Entity
@Table(name = "launch_readiness_verdicts")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LaunchReadinessVerdict {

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

    @Column(name = "scope_key", nullable = false, length = 256)
    private String scopeKey;

    @Column(name = "market", nullable = false, length = 64)
    private String market;

    @Column(name = "channel", nullable = false, length = 64)
    private String channel;

    @Column(name = "locale", nullable = false, length = 32)
    private String locale;

    @Column(name = "proposer_id", nullable = false, length = 128)
    private String proposerId;

    @Column(name = "reviewer_id", nullable = false, length = 128)
    private String reviewerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "verdict_status", nullable = false, length = 32)
    private ReadinessVerdictStatus verdictStatus;

    @Column(name = "completeness_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal completenessPercent;

    @Column(name = "proposal_score", nullable = false)
    private int proposalScore;

    @Column(name = "verdict_signature", nullable = false, length = 128)
    private String verdictSignature;

    @Column(name = "invalidated_by_digest", length = 128)
    private String invalidatedByDigest;

    @Column(name = "detail", columnDefinition = "TEXT")
    private String detail;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;
}
