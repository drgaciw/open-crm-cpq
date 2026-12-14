package com.opencrm.approval.inbox;

import com.opencrm.approval.inbox.DecisionInboxModels.StaleRevisionConflictView;

/**
 * N6.2 fail-closed conflict thrown when a reviewer submits against an older/stale card revision.
 * Carries the exact {@link StaleRevisionConflictView} including {@code revisionDiff} for UI rendering.
 */
public class StaleDecisionCardException extends RuntimeException {

    private final StaleRevisionConflictView conflict;

    public StaleDecisionCardException(StaleRevisionConflictView conflict) {
        super(conflict.message());
        this.conflict = conflict;
    }

    public StaleRevisionConflictView getConflict() {
        return conflict;
    }
}
