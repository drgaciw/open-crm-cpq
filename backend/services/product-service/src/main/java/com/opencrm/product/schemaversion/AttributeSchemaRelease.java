package com.opencrm.product.schemaversion;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * DRG-419 (A2.1..A2.2): Immutable pinned versioned attribute schema release stored in
 * {@code product.attribute_schema_releases}.
 */
@Entity
@Table(name = "attribute_schema_releases")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AttributeSchemaRelease extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "release_id", nullable = false, length = 64)
    private String releaseId;

    @Column(name = "schema_version", nullable = false)
    @Builder.Default
    private int schemaVersion = 1;

    @Column(name = "category_node_id")
    private Long categoryNodeId;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "PINNED";

    @Column(name = "resolved_schema_json", nullable = false, columnDefinition = "TEXT")
    private String resolvedSchemaJson;

    @Column(name = "schema_digest", nullable = false, length = 128)
    private String schemaDigest;

    @Column(name = "pinned_by", nullable = false, length = 128)
    private String pinnedBy;

    @Column(name = "pinned_at", nullable = false)
    private Instant pinnedAt;
}
