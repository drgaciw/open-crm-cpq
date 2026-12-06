package com.opencrm.configuration.model;

import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Configuration Model Cache")
class ConfigurationModelCacheTest {

    private ConfigurationModelCache cache;
    private ConfigurationModelCompiler compiler;

    @BeforeEach
    void setUp() {
        cache = new ConfigurationModelCache();
        compiler = new ConfigurationModelCompiler();
    }

    @Test
    @DisplayName("should compile and cache configuration model per product")
    void cachesCompiledModel() {
        ConfigurationModel first = cache.getOrCompile("product-1", compiler);
        ConfigurationModel second = cache.getOrCompile("product-1", compiler);

        assertThat(second).isSameAs(first);
    }

    @Test
    @DisplayName("should invalidate cache entry when catalog changes")
    void invalidatesOnCatalogChange() {
        ConfigurationModel cached = cache.getOrCompile("product-1", compiler);

        cache.invalidate("product-1");

        assertThat(cache.get("product-1")).isEmpty();
        ConfigurationModel recompiled = cache.getOrCompile("product-1", compiler);
        assertThat(recompiled).isNotSameAs(cached);
    }

    @AfterEach
    void clearCaller() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("rulesAreCachedPerTenantAndProduct")
    void rulesAreCachedPerTenantAndProduct() {
        TestCallers.signInUserInTenant("alice", "tenant-a", null, "DealDesk");
        ConfigurationModel forA = cache.getOrCompile("product-1", compiler);

        TestCallers.signInUserInTenant("bob", "tenant-b", null, "DealDesk");
        ConfigurationModel forB = cache.getOrCompile("product-1", compiler);
        assertThat(forB).isNotSameAs(forA);
        assertThat(cache.getOrCompile("product-1", compiler)).isSameAs(forB);

        TestCallers.signInUserInTenant("alice", "tenant-a", null, "DealDesk");
        assertThat(cache.getOrCompile("product-1", compiler)).isSameAs(forA);
    }

    @Test
    @DisplayName("null tenant matches only null tenant")
    void nullTenantMatchesOnlyNull() {
        ConfigurationModel noTenant = cache.getOrCompile("product-1", compiler);

        TestCallers.signInUserInTenant("alice", "tenant-a", null, "DealDesk");
        assertThat(cache.get("product-1")).isEmpty();
        assertThat(cache.getOrCompile("product-1", compiler)).isNotSameAs(noTenant);

        TestCallers.clear();
        assertThat(cache.getOrCompile("product-1", compiler)).isSameAs(noTenant);
    }

    @Test
    @DisplayName("invalidate clears every tenant's entry for the product only")
    void invalidateClearsEveryTenant() {
        TestCallers.signInUserInTenant("alice", "tenant-a", null, "DealDesk");
        cache.getOrCompile("product-1", compiler);
        ConfigurationModel otherProduct = cache.getOrCompile("product-2", compiler);
        TestCallers.signInUserInTenant("bob", "tenant-b", null, "DealDesk");
        cache.getOrCompile("product-1", compiler);
        TestCallers.clear();
        cache.getOrCompile("product-1", compiler);

        cache.invalidate("product-1");

        assertThat(cache.get("product-1")).isEmpty();
        TestCallers.signInUserInTenant("alice", "tenant-a", null, "DealDesk");
        assertThat(cache.get("product-1")).isEmpty();
        assertThat(cache.get("product-2")).containsSame(otherProduct);
        TestCallers.signInUserInTenant("bob", "tenant-b", null, "DealDesk");
        assertThat(cache.get("product-1")).isEmpty();
    }
}
