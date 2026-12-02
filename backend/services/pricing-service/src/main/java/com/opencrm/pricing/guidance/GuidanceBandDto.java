package com.opencrm.pricing.guidance;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.pricing.customer.CustomerSegment;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** A guidance band; {@code id} is the "source id" reported with lookups. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class GuidanceBandDto {
    private Long id;
    private String uuid;
    private CustomerSegment segment;
    private String productExternalId;
    private BigDecimal volumeFrom;
    private BigDecimal volumeTo;
    private BigDecimal floorPct;
    private BigDecimal targetPct;
    private BigDecimal ceilingPct;
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    private String bandSetVersion;
    private Instant createdAt;
    private Long version;
}
