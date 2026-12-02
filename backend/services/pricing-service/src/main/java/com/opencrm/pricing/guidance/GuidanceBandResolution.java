package com.opencrm.pricing.guidance;

/**
 * Outcome of {@code GetGuidanceBand}. Either a band (with the scope that matched) or a not-found
 * result carrying a human-readable reason. The band carries {@code bandSetVersion} and the source id.
 */
public record GuidanceBandResolution(GuidanceBandDto band, GuidanceBandScope matchedScope, String reason) {

    public static GuidanceBandResolution found(GuidanceBandDto band, GuidanceBandScope scope) {
        return new GuidanceBandResolution(band, scope, null);
    }

    public static GuidanceBandResolution notFound(String reason) {
        return new GuidanceBandResolution(null, null, reason);
    }

    public boolean found() {
        return band != null;
    }
}
