package com.opencrm.pricing.procedure;

import com.opencrm.pricing.procedure.LineInputs.Adjustment;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Shared BASE contracted-price adjustment permission matcher for pricing procedures and pooled schedules.
 * Normalizes the allow-list once per evaluation; pure helper with no Spring container registration.
 */
public final class BaseAdjustmentPermissions {

    private static final String ALL_ADJUSTMENTS = "ADJUSTMENTS";

    private final Set<String> normalized;

    private BaseAdjustmentPermissions(Set<String> normalized) {
        this.normalized = normalized;
    }

    public static BaseAdjustmentPermissions of(Collection<String> allowedAdjustments) {
        return new BaseAdjustmentPermissions(normalize(allowedAdjustments));
    }

    public static Set<String> normalize(Collection<String> allowedAdjustments) {
        if (allowedAdjustments == null || allowedAdjustments.isEmpty()) {
            return Set.of();
        }
        return allowedAdjustments.stream()
                .filter(entry -> entry != null && !entry.isBlank())
                .map(entry -> entry.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean allows(Adjustment.Kind kind, String ruleId, String ruleName) {
        if (normalized.isEmpty()) {
            return false;
        }
        if (normalized.contains(ALL_ADJUSTMENTS)) {
            return true;
        }
        if (kind != null && normalized.contains(kind.name())) {
            return true;
        }
        if (ruleId != null && normalized.contains(ruleId.toUpperCase(Locale.ROOT))) {
            return true;
        }
        return ruleName != null && normalized.contains(ruleName.trim().toUpperCase(Locale.ROOT));
    }

    public boolean allows(Adjustment adjustment) {
        return allows(adjustment.kind(), adjustment.ruleId(), adjustment.ruleName());
    }
}
