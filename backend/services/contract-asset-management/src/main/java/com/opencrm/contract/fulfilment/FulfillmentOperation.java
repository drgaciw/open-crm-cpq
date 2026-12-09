package com.opencrm.contract.fulfilment;

/**
 * DRG-578 fulfilment operation vocabulary.
 *
 * <p>{@link #EXTEND} is reserved and unemitted in slice 1 (OQ1). {@link #REVOKE} and
 * {@link #REGENERATE} are strictly non-compensatable (OQ5).
 */
public enum FulfillmentOperation {
    PROVISION,
    MODIFY,
    EXTEND,
    REVOKE,
    REGENERATE;

    public boolean isNonCompensatable() {
        return this == REVOKE || this == REGENERATE;
    }
}
