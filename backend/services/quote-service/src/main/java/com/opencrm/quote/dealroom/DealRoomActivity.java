package com.opencrm.quote.dealroom;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

import java.time.Instant;

/** DRG-453. Append-only deal room timeline entry. The actor is the server-side caller, never a request field. */
@Entity
@Table(name = "quote_deal_room_activities")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class DealRoomActivity extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -3595278675377805993L;

    @Column(name = "quote_id", nullable = false, updatable = false)
    private Long quoteId;

    @Column(name = "share_id", nullable = false, updatable = false)
    private Long shareId;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "activity_type", nullable = false, length = 20, updatable = false)
    private DealRoomActivityType type;

    @Column(name = "actor", nullable = false, updatable = false)
    private String actor;

    @Column(name = "comment_text", length = 2000, updatable = false)
    private String comment;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;
}
