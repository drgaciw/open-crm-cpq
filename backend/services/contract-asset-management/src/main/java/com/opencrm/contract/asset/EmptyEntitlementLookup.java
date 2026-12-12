package com.opencrm.contract.asset;

import java.util.Optional;

/**
 * Nothing to link yet. {@code entitlementId} stays empty (DRG-654 owner decision, follow-up DRG-700).
 * Registered conditionally via {@link EntitlementLookupConfiguration} only when no other
 * {@link EntitlementLookup} bean (e.g. DRG-460 entitlement ledger) is present.
 */
public class EmptyEntitlementLookup implements EntitlementLookup {

    @Override
    public Optional<String> findEntitlementId(String contractLineId) {
        return Optional.empty();
    }
}
