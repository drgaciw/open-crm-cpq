package com.opencrm.approval.amendment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

/**
 * Turns a persisted quote into the two date/price OQ17 flags.
 *
 * <p>The quote stores absolute {@code arr}, not an amendment delta, so this class does not
 * invent one. A delta is taken only when the quote payload itself carries {@code arrDelta}.</p>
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
            String currency,
            Long version,
            LocalDate startDate,
            LocalDate subscriptionEffectiveDate,
            Instant createdAt,
            BigDecimal arrDelta,
            List<Line> lines
    ) {
    }

    private Oq17Derivation() {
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

    private static boolean explanationOverride(String code) {
        return code != null && code.toUpperCase(Locale.ROOT).contains("OVERRIDE");
    }

    /** A unit price that is not the list price and is not explained by a discount. */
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
