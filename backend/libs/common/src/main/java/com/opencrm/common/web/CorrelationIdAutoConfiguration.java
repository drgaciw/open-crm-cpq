package com.opencrm.common.web;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * Registers {@link CorrelationIdFilter} in every servlet service (DRG-303). It runs ahead of Spring Security's filter
 * chain (order -100) so authentication failures are logged with the correlation id too. The reactive gateway is not a
 * servlet application and does not get it; it forwards an inbound {@code X-Correlation-Id} unchanged.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "opencrm.correlation", name = "enabled", matchIfMissing = true)
public class CorrelationIdAutoConfiguration {

    /** Before Spring Security (-100) and Boot's request-context filters. */
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    @Bean
    @ConditionalOnMissingBean(name = "correlationIdFilterRegistration")
    public FilterRegistrationBean<CorrelationIdFilter> correlationIdFilterRegistration() {
        FilterRegistrationBean<CorrelationIdFilter> registration = new FilterRegistrationBean<>(new CorrelationIdFilter());
        registration.setOrder(ORDER);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
