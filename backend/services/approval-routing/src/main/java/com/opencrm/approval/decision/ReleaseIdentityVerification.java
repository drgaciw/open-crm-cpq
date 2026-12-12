package com.opencrm.approval.decision;

/**
 * DRG-310 (A3.4): release-identity verification and drift quarantine.
 *
 * <p>When an approved release identity is pinned and the observed release differs (or is missing/unverified),
 * the record is quarantined ({@code quarantined = true}), excluded from reuse, and the returned model and
 * observed release identity are retained verbatim for audit. An inferred or requested release is NEVER
 * relabeled as {@code observedReleaseId}.
 */
public record ReleaseIdentityVerification(
        String capabilityProfileVersion,
        String requestedModelId,
        String returnedModelId,
        String approvedReleaseId,
        String observedReleaseId,
        boolean quarantined,
        boolean observedReleaseInferred,
        String quarantineReason) {

    public static final String RELEASE_DRIFT_MISMATCH = "RELEASE_DRIFT_MISMATCH";
    public static final String OBSERVED_RELEASE_UNVERIFIED = "OBSERVED_RELEASE_UNVERIFIED";

    public static ReleaseIdentityVerification verify(
            String capabilityProfileVersion,
            String requestedModelId,
            String returnedModelId,
            String approvedReleaseId,
            String observedReleaseId) {
        String approved = trimToNull(approvedReleaseId);
        String observed = trimToNull(observedReleaseId);
        String requested = trimToNull(requestedModelId);
        String returned = trimToNull(returnedModelId);
        String profile = trimToNull(capabilityProfileVersion);

        // Never infer observedReleaseId from approvedReleaseId or requestedModelId.
        if (approved == null) {
            return new ReleaseIdentityVerification(
                    profile, requested, returned, null, observed, false, false, null);
        }
        if (observed == null) {
            return new ReleaseIdentityVerification(
                    profile,
                    requested,
                    returned,
                    approved,
                    null,
                    true,
                    false,
                    OBSERVED_RELEASE_UNVERIFIED);
        }
        if (!approved.equals(observed)) {
            return new ReleaseIdentityVerification(
                    profile,
                    requested,
                    returned,
                    approved,
                    observed,
                    true,
                    false,
                    RELEASE_DRIFT_MISMATCH);
        }
        return new ReleaseIdentityVerification(
                profile, requested, returned, approved, observed, false, false, null);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
