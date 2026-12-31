package com.opencrm.contract.usage.persistence;

import java.util.Optional;
import java.util.UUID;

/** Loads stored true-up pricing mode for a snapshot. Missing terms mean new excess-only defaults. */
public interface StoredTrueUpTermsLookup {

    Optional<StoredTrueUpTerms> findForSnapshot(UUID tenantId, UUID snapshotId);
}
