package com.opencrm.approval.amendment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

/**
 * OQ17 flags from a persisted quote. The ARR delta is the quote's {@code arr} minus the
 * subscription's {@code activeArr} at the quote's {@code observedRevision}.
 */
final class Oq17Derivation {

    record Line(
            BigDecimal listPrice,
            BigDecimal unitPrice,
            BigDecimal discountRate,
            BigDecimal discountAmount,
            String pricingExplanationCode
    ) {
    }

    record Snapshot(
            String tenantId,
            String accountId,
            String currency,
            Long version,
            String dealType,
            String targetSubscriptionNumber,
            Long observedRevision,
            BigDecimal quoteArr,
            LocalDate startDate,
            LocalDate subscriptionEffectiveDate,
            Instant createdAt,
            List<Line> lines
    ) {
        Snapshot(
                String tenantId,
                String currency,
                Long version,
                String dealType,
                String targetSubscriptionNumber,
                Long observedRevision,
                BigDecimal quoteArr,
                LocalDate startDate,
                LocalDate subscriptionEffectiveDate,
                Instant createdAt,
                List<Line> lines) {
            this(tenantId, null, currency, version, dealType, targetSubscriptionNumber, observedRevision,
                    quoteArr, startDate, subscriptionEffectiveDate, createdAt, lines);
        }
    }

    /** Baseline from the existing subscription ramp-schedule read. {@code unreadable} is a transport failure. */
    record Baseline(BigDecimal activeArr, Long commercialRevision, boolean missing, boolean unreadable) {
        static Baseline notApplicable() {
            return new Baseline(null, null, false, false);
        }

        static Baseline unknown() {
            return new Baseline(null, null, true, false);
        }
    }

    record ArrResult(BigDecimal delta, boolean unknown) {
    }

    private Oq17Derivation() {
    }

    static boolean amendment(Snapshot quote) {
        if (quote == null) {
            return false;
        }
        if (quote.dealType() != null && "AMENDMENT".equalsIgnoreCase(quote.dealType().trim())) {
            return true;
        }
        if (quote.targetSubscriptionNumber() != null && !quote.targetSubscriptionNumber().isBlank()) {
            return true;
        }
        return quote.observedRevision() != null;
    }

    static boolean linesPresent(Snapshot quote) {
        return quote != null && quote.lines() != null && !quote.lines().isEmpty();
    }

    static boolean datesPresent(Snapshot quote) {
        if (quote == null || quote.createdAt() == null) {
            return false;
        }
        return quote.subscriptionEffectiveDate() != null || quote.startDate() != null;
    }

    static boolean overrideTriggered(Snapshot quote) {
        if (quote == null || quote.lines() == null) {
            return false;
        }
        for (Line line : quote.lines()) {
            if (line != null && (explanationOverride(line.pricingExplanationCode()) || manualPrice(line))) {
                return true;
            }
        }
        return false;
    }

    static boolean backdatingTriggered(Snapshot quote) {
        if (quote == null) {
            return false;
        }
        LocalDate effective = quote.subscriptionEffectiveDate() != null
                ? quote.subscriptionEffectiveDate()
                : quote.startDate();
        return effective != null
                && quote.createdAt() != null
                && effective.isBefore(quote.createdAt().atZone(ZoneOffset.UTC).toLocalDate());
    }

    /**
     * Quote ARR minus the baseline ARR when the schedule revision is the quote's observed revision.
     * An amendment whose delta cannot be formed is {@code unknown}, never a silent skip.
     */
    static ArrResult arrDelta(Snapshot quote, Baseline baseline) {
        if (!amendment(quote)) {
            return new ArrResult(null, false);
        }
        if (baseline != null && baseline.unreadable()) {
            return new ArrResult(null, true);
        }
        if (quote.quoteArr() == null || quote.observedRevision() == null
                || baseline == null || baseline.missing() || baseline.activeArr() == null
                || baseline.commercialRevision() == null
                || !quote.observedRevision().equals(baseline.commercialRevision())) {
            return new ArrResult(null, true);
        }
        return new ArrResult(quote.quoteArr().subtract(baseline.activeArr()), false);
    }

    private static boolean explanationOverride(String code) {
        return code != null && code.toUpperCase(Locale.ROOT).contains("OVERRIDE");
    }

    private static boolean manualPrice(Line line) {
        if (line.unitPrice() == null || line.listPrice() == null) {
            return false;
        }
        if (line.unitPrice().compareTo(line.listPrice()) == 0) {
            return false;
        }
        BigDecimal rate = line.discountRate() == null ? BigDecimal.ZERO : line.discountRate();
        BigDecimal amount = line.discountAmount() == null ? BigDecimal.ZERO : line.discountAmount();
        return rate.signum() == 0 && amount.signum() == 0;
    }
}
