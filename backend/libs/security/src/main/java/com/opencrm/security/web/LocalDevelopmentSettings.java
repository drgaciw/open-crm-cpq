package com.opencrm.security.web;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Validates the explicit opt-in for an isolated local stack. */
public final class LocalDevelopmentSettings {
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    private LocalDevelopmentSettings() {
    }

    public static Optional<String> tenantId(OpenCrmSecurityProperties properties, Environment environment) {
        var local = properties.getLocalDevelopment();
        if (!local.isEnabled()) {
            return Optional.empty();
        }
        String address = environment.getProperty("server.address");
        if (OpenCrmSecurityAutoConfiguration.mode(properties, environment) != OpenCrmSecurityProperties.SecurityMode.DEV
                || !environment.acceptsProfiles(Profiles.of("dev"))
                || !"local".equals(environment.getProperty("opencrm.env"))
                || address == null || !LOOPBACK.contains(address)) {
            throw new IllegalStateException("Local development identity requires the dev profile, dev security mode, "
                    + "opencrm.env=local, and a loopback server.address");
        }
        String tenant = local.getTenantId();
        if (tenant == null || tenant.isBlank()) {
            throw new IllegalStateException("Local development identity requires a tenant UUID");
        }
        try {
            String normalized = UUID.fromString(tenant.trim()).toString();
            if (!normalized.equalsIgnoreCase(tenant.trim())) {
                throw new IllegalArgumentException("non-canonical UUID");
            }
            return Optional.of(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Local development identity requires a valid tenant UUID", ex);
        }
    }
}
