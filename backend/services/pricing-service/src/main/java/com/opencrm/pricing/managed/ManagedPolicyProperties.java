package com.opencrm.pricing.managed;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads the existing line-rule flag and the managed-tenant allowlist. Neither default is changed here: the flag stays
 * off and the allowlist stays empty until an operator sets them.
 */
@Component
public class ManagedPolicyProperties {

    private final boolean lineRulesEnabled;
    private final Set<String> tenants;

    public ManagedPolicyProperties(
            @Value("${opencrm.pricing.line-rules.enabled:false}") boolean lineRulesEnabled,
            @Value("${opencrm.pricing.managed.tenants:}") String allowlist) {
        this.lineRulesEnabled = lineRulesEnabled;
        this.tenants = parse(allowlist);
    }

    public boolean lineStageEnabled() {
        return lineRulesEnabled;
    }

    public boolean live(String tenantId) {
        return lineRulesEnabled && tenantId != null && tenants.contains(tenantId.trim());
    }

    private static Set<String> parse(String allowlist) {
        if (allowlist == null || allowlist.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(allowlist.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
