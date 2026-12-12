package com.opencrm.crm.guided;

import java.util.Map;

/**
 * DRG-487 (A1.2): verified guided-selling line-entry / submission result confirming current
 * eligibility re-evaluation and strict preservation of all required configuration constraints.
 */
public record GuidedSelectionVerification(
        Long sessionId,
        String productId,
        String openedEligibilityRevision,
        String verifiedEligibilityRevision,
        Map<String, String> enforcedSelections,
        boolean configurationConstraintsPreserved) {

    public GuidedSelectionVerification {
        enforcedSelections = enforcedSelections == null ? Map.of() : Map.copyOf(enforcedSelections);
    }
}
