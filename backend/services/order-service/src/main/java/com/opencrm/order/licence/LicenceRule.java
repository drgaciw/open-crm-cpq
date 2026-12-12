package com.opencrm.order.licence;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Tenant-scoped deterministic export licence rule (DRG-495 / BC-15-03).
 * Null or {@code "*"} criteria match any value; {@code eccnPattern} supports {@code "*"} glob wildcards
 * (for example {@code "5A002*"}).
 */
public record LicenceRule(
        UUID id,
        String tenantId,
        String ruleCode,
        String eccnPattern,
        String classificationCode,
        String destinationCountry,
        String endUse,
        String licenceType,
        String authority,
        String explanation,
        int priority,
        boolean active,
        Instant createdAt) {

    public boolean matches(String orderDestinationCountry, LicenceItem item) {
        if (!active || item == null) {
            return false;
        }
        if (!matchesExactOrWildcard(destinationCountry, orderDestinationCountry)) {
            return false;
        }
        if (!matchesGlob(eccnPattern, item.eccn())) {
            return false;
        }
        if (!matchesExactOrWildcard(classificationCode, item.classificationCode())) {
            return false;
        }
        return matchesExactOrWildcard(endUse, item.endUse());
    }

    private static boolean matchesExactOrWildcard(String ruleCriterion, String candidate) {
        if (ruleCriterion == null || ruleCriterion.isBlank() || "*".equals(ruleCriterion.trim())) {
            return true;
        }
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        return ruleCriterion.trim().equalsIgnoreCase(candidate.trim());
    }

    /**
     * Linear-time case-insensitive glob matcher supporting {@code *} wildcards without regex backtracking.
     */
    static boolean matchesGlob(String patternRaw, String valueRaw) {
        if (patternRaw == null || patternRaw.isBlank() || "*".equals(patternRaw.trim())) {
            return true;
        }
        if (valueRaw == null || valueRaw.isBlank()) {
            return false;
        }
        String pattern = patternRaw.trim().toUpperCase(Locale.ROOT);
        String value = valueRaw.trim().toUpperCase(Locale.ROOT);
        int p = 0;
        int v = 0;
        int starIdx = -1;
        int matchIdx = 0;
        while (v < value.length()) {
            if (p < pattern.length() && pattern.charAt(p) == value.charAt(v)) {
                p++;
                v++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                starIdx = p++;
                matchIdx = v;
            } else if (starIdx != -1) {
                p = starIdx + 1;
                v = ++matchIdx;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') {
            p++;
        }
        return p == pattern.length();
    }
}
