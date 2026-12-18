package com.opencrm.quote.version;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.Immutable;

/**
 * DRG-450 / BC-05-04. A frozen quote version. Read-only: this class has no setters of its own, Hibernate never
 * issues an update ({@link Immutable}), the repository exposes no delete, and V1_27 refuses UPDATE and DELETE.
 */
@Entity
@Immutable
@Table(name = "quote_versions", uniqueConstraints =
        @UniqueConstraint(name = "uq_quote_versions_quote_number", columnNames = {"quote_id", "version_number"}))
@Getter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class QuoteVersion extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -3657151668004539484L;

    @Column(name = "quote_id", nullable = false, updatable = false)
    private Long quoteId;

    @Column(name = "tenant_id", length = 128, updatable = false)
    private String tenantId;

    @Column(name = "version_number", nullable = false, updatable = false)
    private int versionNumber;

    @Column(name = "quote_status", nullable = false, length = 30, updatable = false)
    private String quoteStatus;

    @Column(name = "revision_reason", length = 1000, updatable = false)
    private String revisionReason;

    @Column(name = "snapshot_json", nullable = false, columnDefinition = "TEXT", updatable = false)
    private String snapshotJson;
}
