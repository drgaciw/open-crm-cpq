package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** One CAM renewal policy version. No tenant field: the token supplies it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RenewalPolicyView(
        UUID id,
        String scopeKind,
        UUID scopeRef,
        int policyVersion,
        String mode,
        String basis,
        BigDecimal upliftPercentPoints,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        BigDecimal maxIncreasePct,
        BigDecimal maxDecreasePct,
        BigDecimal minIncreasePct,
        BigDecimal minUnitAmount,
        Boolean notAboveList,
        String priceAsOf,
        Boolean notBelowExitNet,
        BigDecimal overrideUnitAmount,
        LocalDate priceLockUntil,
        String retentionMarker) {

    public RenewalPolicyView(UUID id, String scopeKind, UUID scopeRef, int policyVersion, String mode,
                             String basis, BigDecimal upliftPercentPoints, LocalDate effectiveFrom,
                             LocalDate effectiveTo) {
        this(id, scopeKind, scopeRef, policyVersion, mode, basis, upliftPercentPoints, effectiveFrom, effectiveTo,
                null, null, null, null, null, null, null, null, null, null);
    }

    public RenewalPolicyView(UUID id, String scopeKind, UUID scopeRef, int policyVersion, String mode,
                             String basis, BigDecimal upliftPercentPoints, LocalDate effectiveFrom,
                             LocalDate effectiveTo, BigDecimal maxIncreasePct, BigDecimal maxDecreasePct,
                             BigDecimal minIncreasePct, BigDecimal minUnitAmount, Boolean notAboveList,
                             String priceAsOf) {
        this(id, scopeKind, scopeRef, policyVersion, mode, basis, upliftPercentPoints, effectiveFrom, effectiveTo,
                maxIncreasePct, maxDecreasePct, minIncreasePct, minUnitAmount, notAboveList, priceAsOf,
                null, null, null, null);
    }

    public BigDecimal effectiveOverrideUnitAmount() {
        if (overrideUnitAmount != null) {
            return overrideUnitAmount;
        }
        String raw = extractMarkerValue(retentionMarker, "overrideUnitAmount=");
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public LocalDate effectivePriceLockUntil() {
        if (priceLockUntil != null) {
            return priceLockUntil;
        }
        String raw = extractMarkerValue(retentionMarker, "priceLockUntil=");
        if (raw == null) {
            return null;
        }
        try {
            return LocalDate.parse(raw);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String extractMarkerValue(String marker, String prefix) {
        if (marker == null || marker.isBlank()) {
            return null;
        }
        for (String token : marker.split("[;,]")) {
            String trimmed = token.trim();
            if (trimmed.startsWith(prefix)) {
                String value = trimmed.substring(prefix.length()).trim();
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }
}
