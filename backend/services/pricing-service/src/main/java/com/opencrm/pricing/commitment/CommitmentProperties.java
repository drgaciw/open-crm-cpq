package com.opencrm.pricing.commitment;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("opencrm.pricing.minimum-spend")
public record CommitmentProperties(boolean enabled) {}
