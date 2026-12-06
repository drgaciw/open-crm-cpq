package com.opencrm.pricing.execution;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * DRG-972: a manual list-price override on a persisted execution is accepted only from a reviewer role. Which roles
 * count as reviewers is an owner decision (proposed: the approval tiers and Admin). Role alone decides: no account or
 * owner scoping. The check sits on the request path before anything is priced or recorded; the request body is read
 * only to see whether an override is present, and the actor is always the verified token's.
 */
@Component
public class PriceOverridePolicy {

    /** Proposed reviewer roles; the owner decision slot is in the PR. */
    static final List<String> REVIEWER_ROLES = List.of("DealDesk", "SalesVP", "CFO", "Admin");

    private final CurrentActor currentActor;

    public PriceOverridePolicy(CurrentActor currentActor) {
        this.currentActor = currentActor;
    }

    /** @throws BusinessException 403 {@code PRICE_OVERRIDE_FORBIDDEN} when the context overrides a price and the caller may not */
    public void requireAllowed(PricingContext context) {
        if (!hasOverride(context) || mayOverride()) {
            return;
        }
        throw new BusinessException("Overriding a list price needs a reviewer role", HttpStatus.FORBIDDEN,
                "PRICE_OVERRIDE_FORBIDDEN");
    }

    private static boolean hasOverride(PricingContext context) {
        if (context == null || context.getLineItems() == null) {
            return false;
        }
        for (PricingLineRequest line : context.getLineItems()) {
            if (line != null && line.getListPriceOverride() != null) {
                return true;
            }
        }
        return false;
    }

    private boolean mayOverride() {
        var caller = currentActor.caller();
        if (caller.isEmpty()) {
            // Only dev mode lets a request without a verified caller act; the chain already refuses it elsewhere.
            return currentActor.unverifiedCallersAllowed();
        }
        Caller who = caller.get();
        return REVIEWER_ROLES.stream().map(EntraRoleAuthorities::authorityFor).anyMatch(who::hasAuthority);
    }
}
