package com.opencrm.quote.lifecycle;

/**
 * Approval-routing seam for a lifecycle submit (ADR-013).
 *
 * <p>A submit may move a change to {@code IN_APPROVAL} only after this port has created the
 * canonical approval-routing row through the quote-service BFF. The caller never supplies a tier;
 * approval-routing derives it from the persisted quote (OQ-560-5 G5-A). Implementations must fail
 * closed: routing unavailability or refusal throws and leaves the change {@code PRICED}.</p>
 */
@FunctionalInterface
public interface LifecycleApprovalRouting {

    /**
     * Creates the approval-routing row for this change or throws.
     *
     * @param change a validated, priced lifecycle change; its status is still {@code PRICED}
     */
    void submit(LifecycleChange change);
}