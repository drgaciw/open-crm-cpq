package com.opencrm.contract.asset;

import java.util.Optional;
import java.util.UUID;

/**
 * Resolves an entitlement for a contract line when one exists.
 * The production lookup is empty until entitlements are available (DRG-700).
 */
@FunctionalInterface
public interface EntitlementLookup {

    Optional<String> findEntitlementId(String contractLineId);

    /**
     * Tenant-aware lookup used by {@link EffectiveAssetActivation} (DRG-700).
     * Defaults to {@link #findEntitlementId(String)} for single-key implementations.
     */
    default Optional<String> findEntitlementId(UUID tenantId, String contractLineId) {
        return findEntitlementId(contractLineId);
    }
}
