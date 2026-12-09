package com.opencrm.ai.enrichment;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Configuration for DRG-513 contact and organization enrichment.
 *
 * <p>Disabled by default ({@code enabled = false}) for every tenant until the evaluation harness
 * reports precision per band above threshold and a tenant explicitly opts in (ADR-028).
 */
@ConfigurationProperties(prefix = "opencrm.ai.enrichment")
public class EnrichmentProperties {

    private boolean enabled = false;
    private Set<String> enabledTenants = new LinkedHashSet<>();
    private int maxFetches = 3;
    private int maxLlmCalls = 2;
    private int maxTotalChars = 24_000;
    private int maxRedirects = 3;
    private double minHighBandPrecision = 0.85;
    private double minMediumBandPrecision = 0.65;
    private double minOverallPrecision = 0.70;

    /**
     * Enrichment runs only when globally enabled AND either {@code enabledTenants} is empty or
     * explicitly contains the caller's verified tenant id.
     */
    public boolean isEnabledForTenant(String tenantId) {
        if (!enabled || tenantId == null || tenantId.isBlank()) {
            return false;
        }
        if (enabledTenants == null || enabledTenants.isEmpty()) {
            return true;
        }
        return enabledTenants.contains(tenantId.trim());
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Set<String> getEnabledTenants() {
        return enabledTenants;
    }

    public void setEnabledTenants(Set<String> enabledTenants) {
        this.enabledTenants = enabledTenants == null ? new LinkedHashSet<>() : new LinkedHashSet<>(enabledTenants);
    }

    public int getMaxFetches() {
        return maxFetches;
    }

    public void setMaxFetches(int maxFetches) {
        this.maxFetches = maxFetches;
    }

    public int getMaxLlmCalls() {
        return maxLlmCalls;
    }

    public void setMaxLlmCalls(int maxLlmCalls) {
        this.maxLlmCalls = maxLlmCalls;
    }

    public int getMaxTotalChars() {
        return maxTotalChars;
    }

    public void setMaxTotalChars(int maxTotalChars) {
        this.maxTotalChars = maxTotalChars;
    }

    public int getMaxRedirects() {
        return maxRedirects;
    }

    public void setMaxRedirects(int maxRedirects) {
        this.maxRedirects = maxRedirects;
    }

    public double getMinHighBandPrecision() {
        return minHighBandPrecision;
    }

    public void setMinHighBandPrecision(double minHighBandPrecision) {
        this.minHighBandPrecision = minHighBandPrecision;
    }

    public double getMinMediumBandPrecision() {
        return minMediumBandPrecision;
    }

    public void setMinMediumBandPrecision(double minMediumBandPrecision) {
        this.minMediumBandPrecision = minMediumBandPrecision;
    }

    public double getMinOverallPrecision() {
        return minOverallPrecision;
    }

    public void setMinOverallPrecision(double minOverallPrecision) {
        this.minOverallPrecision = minOverallPrecision;
    }
}
