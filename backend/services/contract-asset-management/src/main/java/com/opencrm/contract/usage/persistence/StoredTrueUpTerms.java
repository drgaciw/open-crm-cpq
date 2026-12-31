package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.TrueUpPricingMode;

/**
 * Server-stored true-up contract terms for one attested snapshot.
 * {@code verified_trueup_terms} is populated by trusted contract verification, never from the rating request.
 */
public record StoredTrueUpTerms(
        TrueUpPricingMode pricingMode,
        String signedExceptionRef,
        String snapshotHash) {

    public boolean cliff() {
        return pricingMode == TrueUpPricingMode.CLIFF;
    }
}
