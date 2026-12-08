package com.opencrm.contract.usage.ingestion;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the default {@link LoggingUsageIngestionEventPort} unless Wave 10 registers an outbox-backed
 * {@link UsageIngestionEventPort} bean.
 */
@Configuration(proxyBeanMethods = false)
public class UsageIngestionConfiguration {

    @Bean
    @ConditionalOnMissingBean(UsageIngestionEventPort.class)
    UsageIngestionEventPort loggingUsageIngestionEventPort() {
        return new LoggingUsageIngestionEventPort();
    }
}
