package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.function.Function;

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
        BigDecimal marked = extractMarkerValue(retentionMarker, "overrideUnitAmount=", BigDecimal::new);
        return overrideUnitAmount != null ? overrideUnitAmount : marked;
    }

    public LocalDate effectivePriceLockUntil() {
        LocalDate marked = extractMarkerValue(retentionMarker, "priceLockUntil=", LocalDate::parse);
        return priceLockUntil != null ? priceLockUntil : marked;
    }

    private static <T> T extractMarkerValue(String marker, String prefix, Function<String, T> parse) {
        if (marker == null || marker.isBlank()) return null;
        T first = null;
        for (String token : marker.split("[;,]")) {
            String trimmed = token.trim();
            if (!trimmed.startsWith(prefix)) continue;
            try {
                T value = parse.apply(trimmed.substring(prefix.length()).trim());
                if (first == null) first = value;
            } catch (NumberFormatException | DateTimeParseException ex) {
                throw new BusinessException("Malformed renewal price protection",
                        HttpStatus.UNPROCESSABLE_CONTENT, "UNRESOLVED_BASIS");
            }
        }
        return first;
    }
}
