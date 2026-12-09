package com.opencrm.quote.lifecycle;

/**
 * Approval-routing seam for a lifecycle submit (ADR-013).
 *
 * <p>A submit may move a change to {@code IN_APPROVAL} only after this port has created the
 * canonical approval-routing row through the quote-service BFF. The caller never supplies a tier;
 * approval-routing derives it from DRG-443's matrix. Implementations must fail closed: any missing
 * routing fact, unavailable matrix or refusal throws and leaves the change {@code PRICED}.</p>
 *
 * <p>Current blocker: a lifecycle change has no continuation quote id (OQ-560-5) and DRG-443's
 * matrix has no lifecycle routing facts, so no server-side tier can be derived without inventing
 * one. The production binding therefore refuses every submit.</p>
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