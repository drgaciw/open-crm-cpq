package com.opencrm.contract.surrender;

/**
 * DRG-574 perpetual licence commitment status lifecycle.
 *
 * <p>Transitions to {@link #SURRENDERED} ONLY after confirmed revocation evidence is recorded
 * with replacement confirmed and {@code effectiveAt >= notBefore}.</p>
 */
public enum SurrenderCommitmentStatus {
    ACTIVE,
    SURRENDER_PENDING,
    SURRENDERED
}
