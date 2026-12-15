package com.opencrm.contract.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.RenewalPolicyRecord;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One unmerged renewal policy rung in the Accepted ADR D-04 5-rung hierarchy:
 * {@code CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES} (DRG-1033 A2 / DRG-567 L6-R03).
 *
 * <p>{@code RULES} may supply {@code upliftPercentPoints} and {@code retentionMarker} only — never
 * {@code mode}, {@code basis}, {@code priceAsOf}, protection bounds, overrides, or price locks.
 */
public record RenewalPolicyRung(
        String level,
        UUID sourceId,
        Integer policyVersion,
        String mode,
        String basis,
        String priceAsOf,
        BigDecimal upliftPercentPoints,
        BigDecimal maxIncreasePct,
        BigDecimal minIncreasePct,
        BigDecimal minUnitAmount,
        Boolean notAboveList,
        Boolean notBelowExitNet,
        BigDecimal overrideUnitAmount,
        LocalDate priceLockUntil,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String retentionMarker) {

    public RenewalPolicyRung {
        Objects.requireNonNull(level, "level must not be null");
    }

    /** Backward-compatible 15-component constructor. */
    public RenewalPolicyRung(
            String level,
            UUID sourceId,
            Integer policyVersion,
            String mode,
            String basis,
            String priceAsOf,
            BigDecimal upliftPercentPoints,
            BigDecimal maxIncreasePct,
            BigDecimal minIncreasePct,
            BigDecimal minUnitAmount,
            Boolean notBelowExitNet,
            BigDecimal overrideUnitAmount,
            LocalDate priceLockUntil,
            LocalDate effectiveFrom,
            LocalDate effectiveTo) {
        this(level, sourceId, policyVersion, mode, basis, priceAsOf, upliftPercentPoints,
                maxIncreasePct, minIncreasePct, minUnitAmount, null, notBelowExitNet,
                overrideUnitAmount, priceLockUntil, effectiveFrom, effectiveTo, null);
    }

    public static RenewalPolicyRung fromRecord(String level, RenewalPolicyRecord record) {
        if (record == null) {
            return null;
        }
        String marker = record.getRetentionMarker();
        BigDecimal parsedOverride = extractDecimalMarker(marker, "overrideUnitAmount=");
        LocalDate parsedLock = extractDateMarker(marker, "priceLockUntil=");
        return fromRecord(level, record, parsedOverride, parsedLock);
    }

    public static RenewalPolicyRung fromRecord(
            String level,
            RenewalPolicyRecord record,
            BigDecimal overrideUnitAmount,
            LocalDate priceLockUntil) {
        if (record == null) {
            return null;
        }
        return new RenewalPolicyRung(
                level,
                record.getId(),
                record.getPolicyVersion(),
                record.getMode(),
                record.getBasis(),
                record.getPriceAsOf(),
                record.getUpliftPercentPoints(),
                record.getMaxIncreasePct(),
                record.getMinIncreasePct(),
                record.getMinUnitAmount(),
                record.getNotAboveList(),
                record.getNotBelowExitNet(),
                overrideUnitAmount,
                priceLockUntil,
                record.getEffectiveFrom(),
                record.getEffectiveTo(),
                record.getRetentionMarker()
        );
    }

    public static Builder builder(String level) {
        return new Builder(level);
    }

    public boolean isEffectiveOn(LocalDate effectiveOn) {
        if (effectiveOn == null) {
            return true;
        }
        if (effectiveFrom != null && effectiveOn.isBefore(effectiveFrom)) {
            return false;
        }
        return effectiveTo == null || !effectiveOn.isAfter(effectiveTo);
    }

    private static BigDecimal extractDecimalMarker(String marker, String prefix) {
        String raw = findMarkerValue(marker, prefix);
        if (raw == null) {
            return null;
        }
        if (raw.isEmpty()) {
            throw new BusinessException(
                    "Malformed " + prefix + " marker in retentionMarker: value is blank",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }
        try {
            BigDecimal parsed = new BigDecimal(raw);
            if (parsed.signum() < 0) {
                throw new BusinessException(
                        "Malformed " + prefix + " marker in retentionMarker: value must be non-negative",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "UNRESOLVED_BASIS");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BusinessException(
                    "Malformed " + prefix + " marker in retentionMarker: " + raw,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }
    }

    private static LocalDate extractDateMarker(String marker, String prefix) {
        String raw = findMarkerValue(marker, prefix);
        if (raw == null) {
            return null;
        }
        if (raw.isEmpty()) {
            throw new BusinessException(
                    "Malformed " + prefix + " marker in retentionMarker: date is blank",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }
        try {
            return LocalDate.parse(raw);
        } catch (Exception ex) {
            throw new BusinessException(
                    "Malformed " + prefix + " marker in retentionMarker: " + raw,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }
    }

    /**
     * Returns {@code null} when {@code prefix} is absent, {@code ""} when {@code prefix} is present with an
     * empty value (which callers reject fail-closed), or the trimmed value when present.
     */
    private static String findMarkerValue(String marker, String prefix) {
        if (marker == null || marker.isBlank()) {
            return null;
        }
        for (String token : marker.split("[;,]")) {
            String trimmed = token.trim();
            if (trimmed.startsWith(prefix)) {
                return trimmed.substring(prefix.length()).trim();
            }
        }
        return null;
    }

    public static final class Builder {
        private final String level;
        private UUID sourceId;
        private Integer policyVersion;
        private String mode;
        private String basis;
        private String priceAsOf;
        private BigDecimal upliftPercentPoints;
        private BigDecimal maxIncreasePct;
        private BigDecimal minIncreasePct;
        private BigDecimal minUnitAmount;
        private Boolean notAboveList;
        private Boolean notBelowExitNet;
        private BigDecimal overrideUnitAmount;
        private LocalDate priceLockUntil;
        private LocalDate effectiveFrom;
        private LocalDate effectiveTo;
        private String retentionMarker;

        private Builder(String level) {
            this.level = Objects.requireNonNull(level, "level must not be null");
        }

        public Builder sourceId(UUID sourceId) { this.sourceId = sourceId; return this; }
        public Builder policyVersion(Integer policyVersion) { this.policyVersion = policyVersion; return this; }
        public Builder mode(String mode) { this.mode = mode; return this; }
        public Builder basis(String basis) { this.basis = basis; return this; }
        public Builder priceAsOf(String priceAsOf) { this.priceAsOf = priceAsOf; return this; }
        public Builder upliftPercentPoints(BigDecimal pct) { this.upliftPercentPoints = pct; return this; }
        public Builder maxIncreasePct(BigDecimal pct) { this.maxIncreasePct = pct; return this; }
        public Builder minIncreasePct(BigDecimal pct) { this.minIncreasePct = pct; return this; }
        public Builder minUnitAmount(BigDecimal amt) { this.minUnitAmount = amt; return this; }
        public Builder notAboveList(Boolean flag) { this.notAboveList = flag; return this; }
        public Builder notBelowExitNet(Boolean flag) { this.notBelowExitNet = flag; return this; }
        public Builder overrideUnitAmount(BigDecimal amt) { this.overrideUnitAmount = amt; return this; }
        public Builder priceLockUntil(LocalDate date) { this.priceLockUntil = date; return this; }
        public Builder effectiveFrom(LocalDate date) { this.effectiveFrom = date; return this; }
        public Builder effectiveTo(LocalDate date) { this.effectiveTo = date; return this; }
        public Builder retentionMarker(String marker) { this.retentionMarker = marker; return this; }

        public RenewalPolicyRung build() {
            return new RenewalPolicyRung(
                    level,
                    sourceId,
                    policyVersion,
                    mode,
                    basis,
                    priceAsOf,
                    upliftPercentPoints,
                    maxIncreasePct,
                    minIncreasePct,
                    minUnitAmount,
                    notAboveList,
                    notBelowExitNet,
                    overrideUnitAmount,
                    priceLockUntil,
                    effectiveFrom,
                    effectiveTo,
                    retentionMarker
            );
        }
    }
}
