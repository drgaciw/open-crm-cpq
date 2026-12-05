package com.opencrm.crm.fields;

import java.util.Locale;

/** ADR-031 D-06: a saved view is private to its owner or shared within the tenant. */
public enum SavedViewVisibility {
    PRIVATE,
    TENANT;

    public String stored() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static SavedViewVisibility fromStored(String value) {
        for (SavedViewVisibility visibility : values()) {
            if (visibility.stored().equals(value)) {
                return visibility;
            }
        }
        throw new IllegalArgumentException("Unknown saved view visibility: " + value);
    }
}
