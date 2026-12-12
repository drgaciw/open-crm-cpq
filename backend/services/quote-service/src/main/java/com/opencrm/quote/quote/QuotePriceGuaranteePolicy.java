package com.opencrm.quote.quote;

import java.time.LocalDate;
import java.util.Objects;

/**
 * DRG-996 (A7 / T17): evaluates quote price-guarantee pinning and external dependency drift
 * across lifecycle states.
 *
 * <ul>
 *   <li>{@link QuoteStatus#ACCEPTED}: immutable — always replays at the accepted price regardless of
 *       later catalog changes or {@code priceGuaranteeEndDate}.</li>
 *   <li>{@link QuoteStatus#SENT}: pinned while {@code asOf <= priceGuaranteeEndDate}; once
 *       {@code asOf > priceGuaranteeEndDate}, requires a fresh revision/recalculation
 *       ({@code priceStale = true}, {@code PRICE_GUARANTEE_EXPIRED}).</li>
 *   <li>Open/unsent quotes ({@code DRAFT}, {@code IN_REVIEW}, {@code PENDING_APPROVAL}, {@code APPROVED},
 *       {@code REJECTED}): no sent-offer guarantee — external input drift invalidates immediately
 *       ({@code priceStale = true} and invalidates prior {@code APPROVED} state).</li>
 * </ul>
 */
public final class QuotePriceGuaranteePolicy {

    public static final String PRICE_GUARANTEE_EXPIRED = "PRICE_GUARANTEE_EXPIRED";
    public static final String STALE_PRICE = "STALE_PRICE";

    private QuotePriceGuaranteePolicy() {
    }

    public enum Outcome {
        ACCEPTED_IMMUTABLE,
        GUARANTEED_PINNED,
        GUARANTEE_EXPIRED,
        DRIFT_INVALIDATED,
        UNCHANGED
    }

    public record Evaluation(
            Outcome outcome,
            boolean priceStale,
            boolean approvalInvalidated,
            String errorCode,
            String reason) {

        public boolean requiresFreshRevision() {
            return outcome == Outcome.GUARANTEE_EXPIRED || outcome == Outcome.DRIFT_INVALIDATED;
        }
    }

    public static boolean isPastPriceGuarantee(Quote quote, LocalDate today) {
        return quote != null
                && quote.getPriceGuaranteeEndDate() != null
                && today != null
                && quote.getPriceGuaranteeEndDate().isBefore(today);
    }

    public static Evaluation evaluate(Quote quote, LocalDate asOf, String currentDependencyDigest) {
        Objects.requireNonNull(quote, "quote");
        QuoteStatus status = quote.getStatus();
        if (status == QuoteStatus.ACCEPTED) {
            return new Evaluation(
                    Outcome.ACCEPTED_IMMUTABLE,
                    false,
                    false,
                    null,
                    "Accepted quote pricing is immutable and replays at its accepted price");
        }

        boolean digestDrifted = currentDependencyDigest != null
                && !currentDependencyDigest.isBlank()
                && quote.getCommercialDependencyDigest() != null
                && !quote.getCommercialDependencyDigest().equals(currentDependencyDigest);

        if (status == QuoteStatus.SENT) {
            LocalDate guaranteeEnd = quote.getPriceGuaranteeEndDate();
            if (guaranteeEnd != null) {
                if (asOf != null && asOf.isAfter(guaranteeEnd)) {
                    return new Evaluation(
                            Outcome.GUARANTEE_EXPIRED,
                            true,
                            true,
                            PRICE_GUARANTEE_EXPIRED,
                            "Sent offer price guarantee ended on " + guaranteeEnd + "; fresh revision or recalculation required");
                }
                return new Evaluation(
                        Outcome.GUARANTEED_PINNED,
                        false,
                        false,
                        null,
                        "Sent offer remains pinned under price guarantee through " + guaranteeEnd);
            }
            if (digestDrifted) {
                return new Evaluation(
                        Outcome.DRIFT_INVALIDATED,
                        true,
                        true,
                        STALE_PRICE,
                        "Sent offer without a price guarantee drifted from its calculated commercial digest");
            }
            return new Evaluation(Outcome.UNCHANGED, quote.isPriceStale(), false, null, "No pricing drift detected");
        }

        // Open / unsent quotes (DRAFT, IN_REVIEW, PENDING_APPROVAL, APPROVED, REJECTED):
        // commercial input drift invalidates immediately even if a future priceGuaranteeEndDate is configured.
        if (digestDrifted) {
            return new Evaluation(
                    Outcome.DRIFT_INVALIDATED,
                    true,
                    quote.getApprovalState() == ApprovalState.APPROVED || status == QuoteStatus.APPROVED,
                    STALE_PRICE,
                    "Open quote commercial inputs drifted from its calculated digest; recalculation required");
        }
        return new Evaluation(Outcome.UNCHANGED, quote.isPriceStale(), false, null, "No pricing drift detected");
    }
}
