package com.opencrm.contract.commitment;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("opencrm.contract.minimum-spend")
public record CommitmentProperties(boolean enabled) {}
