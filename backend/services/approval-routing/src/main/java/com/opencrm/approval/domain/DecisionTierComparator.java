package com.opencrm.approval.domain;

/**
 * DRG-443 (A2.3): explicit tier comparator enforcing strict vocabulary separation between
 * {@link DecisionTierVocabulary#DISCOUNT_REVIEW} ({@code MANAGER}, {@code DIRECTOR}, {@code VP_SALES})
 * and {@link DecisionTierVocabulary#QUOTE_APPROVAL} ({@code DEAL_DESK}, {@code SALES_VP}, {@code CFO}).
 *
 * <p>NEVER infers cross-workflow agreement by string similarity (e.g., {@code VP_SALES} vs {@code SALES_VP}
 * always yields {@link ComparisonOutcome#INCOMPARABLE_VOCABULARIES} with {@code equivalent = false}).
 */
public final class DecisionTierComparator {

    private DecisionTierComparator() {
    }

    public enum ComparisonOutcome {
        MATCH,
        DIFFERENT_TIER,
        INCOMPARABLE_VOCABULARIES,
        INVALID_TIER
    }

    public record ComparisonResult(
            ComparisonOutcome outcome,
            boolean equivalent,
            DecisionTierVocabulary leftVocabulary,
            String leftTier,
            DecisionTierVocabulary rightVocabulary,
            String rightTier,
            String reason) {
    }

    public static ComparisonResult compare(
            DecisionTierVocabulary leftVocabulary,
            String leftTier,
            DecisionTierVocabulary rightVocabulary,
            String rightTier) {
        String normalizedLeft = DecisionTierVocabulary.normalize(leftTier);
        String normalizedRight = DecisionTierVocabulary.normalize(rightTier);

        if (leftVocabulary == null || rightVocabulary == null || leftVocabulary != rightVocabulary) {
            return new ComparisonResult(
                    ComparisonOutcome.INCOMPARABLE_VOCABULARIES,
                    false,
                    leftVocabulary,
                    normalizedLeft,
                    rightVocabulary,
                    normalizedRight,
                    "Tiers belong to distinct vocabularies (" + leftVocabulary + " vs " + rightVocabulary
                            + ") and cannot be equated by string similarity");
        }
        if (normalizedLeft == null || !leftVocabulary.contains(normalizedLeft)
                || normalizedRight == null || !rightVocabulary.contains(normalizedRight)) {
            return new ComparisonResult(
                    ComparisonOutcome.INVALID_TIER,
                    false,
                    leftVocabulary,
                    normalizedLeft,
                    rightVocabulary,
                    normalizedRight,
                    "One or both tiers are outside vocabulary " + leftVocabulary);
        }
        if (normalizedLeft.equals(normalizedRight)) {
            return new ComparisonResult(
                    ComparisonOutcome.MATCH,
                    true,
                    leftVocabulary,
                    normalizedLeft,
                    rightVocabulary,
                    normalizedRight,
                    "Exact match within vocabulary " + leftVocabulary);
        }
        return new ComparisonResult(
                ComparisonOutcome.DIFFERENT_TIER,
                false,
                leftVocabulary,
                normalizedLeft,
                rightVocabulary,
                normalizedRight,
                "Different tiers within vocabulary " + leftVocabulary + ": " + normalizedLeft + " vs " + normalizedRight);
    }
}
