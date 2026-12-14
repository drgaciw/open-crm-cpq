package com.opencrm.quote.dealroom;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

import java.time.Instant;

/**
 * DRG-453 / BC-05-07. One ShareToDealRoom of a SENT quote, with its single-use AcceptanceToken bound to the quote as
 * it stood when shared: the quote's optimistic version and a digest of its commercial snapshot. Only the SHA-256 of
 * the token is stored.
 */
@Entity
@Table(name = "quote_deal_room_shares")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class DealRoomShare extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 7513656199165491392L;

    @Column(name = "quote_id", nullable = false, updatable = false)
    private Long quoteId;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "quote_version", nullable = false, updatable = false)
    private long quoteVersion;

    @Column(name = "quote_digest", nullable = false, length = 64, updatable = false)
    private String quoteDigest;

    @Column(name = "token_hash", nullable = false, length = 64, updatable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "consumed_by")
    private String consumedBy;

    @Column(name = "revoked_at")
    private Instant revokedAt;
}
