package com.opencrm.pricing.guidance;

import com.opencrm.pricing.customer.CustomerSegment;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Request to record a guidance band. Semantics are documented on {@link GuidanceBand}. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GuidanceBandRecordRequest {

    @NotNull
    private CustomerSegment segment;
    /** Null or blank = segment-wide. */
    private String productExternalId;
    /** Inclusive; defaults to 0 when omitted. */
    private BigDecimal volumeFrom;
    /** Exclusive; null = open-ended. */
    private BigDecimal volumeTo;
    @NotNull
    private BigDecimal floorPct;
    @NotNull
    private BigDecimal targetPct;
    @NotNull
    private BigDecimal ceilingPct;
    @NotNull
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    @NotBlank
    private String bandSetVersion;
}
