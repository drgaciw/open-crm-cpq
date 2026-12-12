package com.opencrm.pricing.releasecheck;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bulk simulation reads an unscoped catalog. Only enable for an isolated, single-tenant sandbox. */
@ConfigurationProperties("opencrm.pricing.release-check")
public record ReleaseCheckProperties(boolean enabled, String tenantId, boolean recordedAdviceEnabled) {}
