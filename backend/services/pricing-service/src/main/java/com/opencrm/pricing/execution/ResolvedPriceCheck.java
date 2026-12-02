package com.opencrm.pricing.execution;

import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProduct;

import java.util.Map;

/**
 * A caller's veto over the very price sources one execution is about to price from. It throws to stop the execution
 * before anything is priced or recorded.
 */
@FunctionalInterface
public interface ResolvedPriceCheck {

    void check(ResolveBatchResponse priceBook, Map<String, PricingProduct> catalog);
}
