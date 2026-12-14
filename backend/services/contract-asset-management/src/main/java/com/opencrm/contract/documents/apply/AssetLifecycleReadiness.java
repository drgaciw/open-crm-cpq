package com.opencrm.contract.documents.apply;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-625 configurable S4 installed-asset lifecycle readiness and per-tenant rollout gate.
 *
 * <p>Defaults strictly fail-closed ({@code opencrm.amendment.s4.enabled=false}, empty
 * {@code opencrm.amendment.routing.document-path-tenants}). Even when S4 is enabled globally,
 * {@link #isReadyForTenant(UUID)} stays fail-closed for any tenant not explicitly listed in the
 * allow-list.
 */
@Component
public class AssetLifecycleReadiness {

    public static final String S4_ENABLED_PROPERTY = "opencrm.amendment.s4.enabled";
    public static final String DOCUMENT_PATH_TENANTS_PROPERTY = "opencrm.amendment.routing.document-path-tenants";

    private final boolean s4Enabled;
    private final Set<String> allowedTenants;

    /** Default fail-closed readiness (s4Enabled=false, empty tenant allow-list). */
    public AssetLifecycleReadiness() {
        this(false, "");
    }

    @Autowired
    public AssetLifecycleReadiness(
            @Value("${opencrm.amendment.s4.enabled:false}") boolean s4Enabled,
            @Value("${opencrm.amendment.routing.document-path-tenants:}") String documentPathTenants) {
        this.s4Enabled = s4Enabled;
        this.allowedTenants = parseAllowedTenants(documentPathTenants);
    }

    /** True only when S4 asset-lifecycle execution is explicitly enabled. */
    public boolean isReady() {
        return s4Enabled;
    }

    /**
     * Real instances enforce per-tenant opt-in via {@link #isReadyForTenant(UUID)}.
     * Mockito mocks default to {@code false}, preserving existing unit/integration tests that stub {@link #isReady()}.
     */
    public boolean isTenantScoped() {
        return true;
    }

    /** Fail-closed per-tenant S4 gate: requires both S4 enabled and explicit tenant opt-in. */
    public boolean isReadyForTenant(UUID tenantId) {
        if (!s4Enabled || tenantId == null || allowedTenants.isEmpty()) {
            return false;
        }
        return allowedTenants.contains(tenantId.toString().toLowerCase(Locale.ROOT));
    }

    public Set<String> allowedTenants() {
        return allowedTenants;
    }

    private static Set<String> parseAllowedTenants(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split(","))
                .map(text -> text.trim())
                .filter(token -> !token.isEmpty())
                .map(token -> token.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }
}
