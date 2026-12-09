package com.opencrm.contract.workqueue;

/**
 * DRG-597 saved-view work queue presets on the shared {@code /api/v1/lifecycle-changes}
 * collection. Each preset partitions shared {@code amendment_documents} rows strictly by
 * {@code intent} without creating duplicate queue tables.
 */
public enum WorkQueuePreset {

    RENEWALS("RENEW"),
    AMENDMENTS("AMEND");

    private final String intent;

    WorkQueuePreset(String intent) {
        this.intent = intent;
    }

    public String intent() {
        return intent;
    }
}
