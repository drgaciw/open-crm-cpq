package com.opencrm.pricing.execution;

import org.springframework.stereotype.Component;

import java.util.List;

/** DRG-972: chooses the audit shape for the caller. */
@Component
public class PricingAuditViews {

    public List<?> forCaller(List<PricingAuditLog> logs) {
        return logs;
    }
}
