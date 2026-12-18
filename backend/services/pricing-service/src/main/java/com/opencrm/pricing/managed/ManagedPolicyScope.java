package com.opencrm.pricing.managed;

import java.time.LocalDate;
import java.util.Objects;

/** Half-open dates and wildcard scope. A null scope value matches any requested value. */
final class ManagedPolicyScope {

    private ManagedPolicyScope() {
    }

    static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    static boolean contains(LocalDate start, LocalDate end, LocalDate date) {
        return date != null && start != null && !date.isBefore(start) && (end == null || date.isBefore(end));
    }

    static boolean overlaps(LocalDate leftStart, LocalDate leftEnd, LocalDate rightStart, LocalDate rightEnd) {
        return startsBefore(leftStart, rightEnd) && startsBefore(rightStart, leftEnd);
    }

    /** True when the new window completely covers the old one, so the old snapshot can be superseded. */
    static boolean covers(LocalDate newStart, LocalDate newEnd, LocalDate oldStart, LocalDate oldEnd) {
        if (newStart == null || oldStart == null || newStart.isAfter(oldStart)) {
            return false;
        }
        if (newEnd == null) {
            return true;
        }
        return oldEnd != null && !newEnd.isBefore(oldEnd);
    }

    static boolean same(String leftRegion, String leftSegment, String leftDeal, String rightRegion,
                        String rightSegment, String rightDeal) {
        return Objects.equals(leftRegion, rightRegion) && Objects.equals(leftSegment, rightSegment)
                && Objects.equals(leftDeal, rightDeal);
    }

    static boolean disjoint(String leftRegion, String leftSegment, String leftDeal, String rightRegion,
                            String rightSegment, String rightDeal) {
        return conflicts(leftRegion, rightRegion) || conflicts(leftSegment, rightSegment)
                || conflicts(leftDeal, rightDeal);
    }

    static boolean nested(String leftRegion, String leftSegment, String leftDeal, String rightRegion,
                          String rightSegment, String rightDeal) {
        return refines(leftRegion, leftSegment, leftDeal, rightRegion, rightSegment, rightDeal)
                || refines(rightRegion, rightSegment, rightDeal, leftRegion, leftSegment, leftDeal);
    }

    /** True when both scopes can match one point at the same specificity. Identical scopes are not a tie. */
    static boolean tie(String leftRegion, String leftSegment, String leftDeal, String rightRegion,
                       String rightSegment, String rightDeal) {
        if (same(leftRegion, leftSegment, leftDeal, rightRegion, rightSegment, rightDeal)) {
            return false;
        }
        if (disjoint(leftRegion, leftSegment, leftDeal, rightRegion, rightSegment, rightDeal)) {
            return false;
        }
        return !nested(leftRegion, leftSegment, leftDeal, rightRegion, rightSegment, rightDeal);
    }

    static boolean matches(String policyRegion, String policySegment, String policyDeal, String queryRegion,
                           String querySegment, String queryDeal) {
        return dimension(policyRegion, queryRegion) && dimension(policySegment, querySegment)
                && dimension(policyDeal, queryDeal);
    }

    static int specificity(String region, String segment, String dealType) {
        return (region == null ? 0 : 1) + (segment == null ? 0 : 1) + (dealType == null ? 0 : 1);
    }

    private static boolean refines(String specificRegion, String specificSegment, String specificDeal,
                                   String broadRegion, String broadSegment, String broadDeal) {
        return specificity(specificRegion, specificSegment, specificDeal) > specificity(broadRegion, broadSegment, broadDeal)
                && compatible(specificRegion, broadRegion) && compatible(specificSegment, broadSegment)
                && compatible(specificDeal, broadDeal);
    }

    private static boolean compatible(String specific, String broad) {
        return broad == null || broad.equals(specific);
    }

    private static boolean conflicts(String left, String right) {
        return left != null && right != null && !left.equals(right);
    }

    private static boolean dimension(String policy, String query) {
        return policy == null || policy.equals(query);
    }

    private static boolean startsBefore(LocalDate start, LocalDate endExclusive) {
        return start != null && (endExclusive == null || start.isBefore(endExclusive));
    }
}
