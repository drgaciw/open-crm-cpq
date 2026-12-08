package com.opencrm.contract.usage.provenance;

/**
 * DRG-570 lifecycle state of a true-up meter snapshot. Once {@link #FROZEN}, the snapshot
 * and its pinned readings are immutable (enforced by DB trigger SQLSTATE 42501).
 */
public enum TrueUpSnapshotStatus {
    OPEN,
    FROZEN
}
