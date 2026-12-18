package com.opencrm.pricing.guidance;

import com.opencrm.common.entity.BaseEntity;
import com.opencrm.pricing.customer.CustomerSegment;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DRG-438 guidance band: floor / target / ceiling margin fractions (0.20 = 20%) for a customer
 * segment, an optional product and a volume range.
 *
 * <p>Design (owner may revisit): versioning is by effective-dated windows. A band is valid for
 * {@code [effectiveFrom, effectiveTo]} (inclusive, open when {@code effectiveTo} is null) and
 * {@code [volumeFrom, volumeTo)} (inclusive/exclusive, open when {@code volumeTo} is null).
 * {@code productExternalId == null} means "every product in the segment". {@code bandSetVersion}
 * is a human label for the published band set; the row id is the precise source of a lookup.
 * Overlap within one segment+product scope is rejected by the V14 exclusion constraint.
 */
@Entity
@Table(name = "guidance_bands", indexes = {
        @Index(name = "idx_guidance_band_lookup", columnList = "segment, product_external_id, effective_from")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class GuidanceBand extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = 3733948868435939482L;

    @Enumerated(EnumType.STRING)
    @Column(name = "segment", nullable = false, length = 30)
    private CustomerSegment segment;

    /** Null = segment-wide band. */
    @Column(name = "product_external_id")
    private String productExternalId;

    @Column(name = "volume_from", nullable = false, precision = 19, scale = 4)
    private BigDecimal volumeFrom;

    /** Exclusive upper bound; null = open-ended. */
    @Column(name = "volume_to", precision = 19, scale = 4)
    private BigDecimal volumeTo;

    @Column(name = "floor_pct", nullable = false, precision = 7, scale = 4)
    private BigDecimal floorPct;

    @Column(name = "target_pct", nullable = false, precision = 7, scale = 4)
    private BigDecimal targetPct;

    @Column(name = "ceiling_pct", nullable = false, precision = 7, scale = 4)
    private BigDecimal ceilingPct;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    /** Inclusive; null = open-ended. */
    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "band_set_version", nullable = false, length = 100)
    private String bandSetVersion;
}
