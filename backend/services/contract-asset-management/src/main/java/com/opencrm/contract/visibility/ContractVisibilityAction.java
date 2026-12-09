package com.opencrm.contract.visibility;

/**
 * DRG-595 actions evaluated against the contract visibility and ownership matrix.
 */
public enum ContractVisibilityAction {
    READ(false),
    READ_AUDIT(false),
    EDIT(true),
    SUBMIT(true),
    APPROVE(true),
    EXECUTE(true),
    TRANSFER_OWNER(true);

    private final boolean mutating;

    ContractVisibilityAction(boolean mutating) {
        this.mutating = mutating;
    }

    public boolean isMutating() {
        return mutating;
    }
}
