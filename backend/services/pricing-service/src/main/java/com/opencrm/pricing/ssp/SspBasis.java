package com.opencrm.pricing.ssp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Atomic, versioned input to BC-11, in request order. */
public record SspBasis(String basisId, String originalBasisId, String contractId, int revision,
                       String currencyCode, LocalDate asOfDate, String approvalRef, List<Line> lines) {
    public record Line(String obligationId, String productExternalId, String unit, String segment,
                       BigDecimal ssp, String source, String version, LocalDate validFrom, LocalDate validTo) {}
}
