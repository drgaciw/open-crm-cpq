package com.opencrm.pricing.execution;

import com.opencrm.pricing.waterfall.PricingContext;
import org.springframework.stereotype.Component;

/** DRG-972: who may send a manual list-price override on a persisted execution. */
@Component
public class PriceOverridePolicy {

    public void requireAllowed(PricingContext context) {
        // stub
    }
}
