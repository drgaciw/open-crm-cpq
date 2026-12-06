package com.opencrm.configuration.model;

import com.opencrm.configuration.session.ConfigurationSessionTenantResolver;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory compile cache for configuration models, invalidated on catalog changes. Entries are keyed by
 * (caller tenant, product id); a caller with no tenant is never cached
 * (always compiled fresh). Invalidation
 * is by product id and clears every tenant's entry.
 */
@Component
public class ConfigurationModelCache {

    private final Map<Key, ConfigurationModel> cache = new ConcurrentHashMap<>();

    public ConfigurationModel getOrCompile(String productId, ConfigurationModelCompiler compiler) {
        Key key = key(productId);
        if (key.tenantId() == null) {
            return compiler.compile(productId);
        }
        return cache.computeIfAbsent(key, k -> compiler.compile(productId));
    }

    public Optional<ConfigurationModel> get(String productId) {
        return Optional.ofNullable(cache.get(key(productId)));
    }

    public void invalidate(String productId) {
        cache.keySet().removeIf(k -> k.productId().equals(productId));
    }

    public void clear() {
        cache.clear();
    }

    private static Key key(String productId) {
        return new Key(ConfigurationSessionTenantResolver.currentCacheTenantId(), productId);
    }

    private record Key(String tenantId, String productId) {}
}
