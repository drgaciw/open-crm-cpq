package com.opencrm.contract.usage.ingestion;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Fail-closed {@code Admin}-only security gate for DRG-557 / DRG-470 meter definitions and usage
 * ingestion endpoints (ADR-016), matching sibling {@code RenewalOpportunitySecurityConfiguration}.
 */
@Configuration(proxyBeanMethods = false)
class UsageIngestionSecurityConfiguration {

    static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer usageIngestionAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules
                .requestMatchers(
                        UsageIngestionController.METERS_PATH,
                        UsageIngestionController.METERS_PATH + "/**",
                        UsageIngestionController.USAGE_RECORDS_PATH,
                        UsageIngestionController.USAGE_RECORDS_PATH + "/**")
                .hasAuthority(authority);
    }
}
