package com.opencrm.crm.fields;

/**
 * Operators a saved view filter condition may use. Keys are validated against the field registry;
 * type-aware value checks belong to the BC-12-10 filter grammar (DRG-515).
 */
public enum SavedViewOperator {
    EQ,
    NEQ,
    CONTAINS,
    GT,
    GTE,
    LT,
    LTE,
    IS_EMPTY,
    IS_NOT_EMPTY;

    public boolean takesValue() {
        return this != IS_EMPTY && this != IS_NOT_EMPTY;
    }
}
