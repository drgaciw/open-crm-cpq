package com.opencrm.document.domain;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.Immutable;

/**
 * One rendered document of a rendition, for a quote version, locale and format. Written once: Hibernate never updates
 * it and the database rejects UPDATE and DELETE (V1_8).
 */
@Entity
@Immutable
@Table(name = "rendition_files")
@Getter
@NoArgsConstructor
@SuperBuilder
public class RenditionFile extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 2442519539640067652L;

    @Column(name = "tenant_id", nullable = false, updatable = false, length = 100)
    private String tenantId;
    @Column(name = "rendition_id", nullable = false, updatable = false)
    private Long renditionId;
    @Column(name = "quote_id", nullable = false, updatable = false)
    private String quoteId;
    @Column(name = "quote_version", nullable = false, updatable = false)
    private int quoteVersion;
    @Column(nullable = false, updatable = false, length = 20)
    private String locale;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private RenditionFormat format;
    @Column(name = "snapshot_source", nullable = false, updatable = false, length = 30)
    private String snapshotSource;
    @Column(name = "snapshot_json", nullable = false, updatable = false, columnDefinition = "TEXT")
    private String snapshotJson;
    @Column(name = "snapshot_sha256", nullable = false, updatable = false, length = 64)
    private String snapshotSha256;
    @Column(nullable = false, updatable = false, columnDefinition = "bytea")
    private byte[] content;
    @Column(nullable = false, updatable = false, length = 64)
    private String sha256;
    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;
    @Column(name = "rendered_by", nullable = false, updatable = false)
    private String renderedBy;
    @Column(name = "rendered_at", nullable = false, updatable = false)
    private Instant renderedAt;
}
