package com.opencrm.crm.retention;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Retention windows decide how long archived customer data is kept, and a legal hold release removes a purge
 * block, so both need the ADR-016 app role {@code Admin} ({@code ROLE_ADMIN}), as cost basis and calculation-trace
 * replay do. Service tokens ({@code Internal.Invoke}) are not admitted. In {@code dev} mode the chain permits
 * everything, as for every other API.
 */
@Configuration(proxyBeanMethods = false)
class RetentionSecurityConfiguration {

    static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer retentionAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules.requestMatchers(RetentionController.PATH + "/**").hasAuthority(authority);
    }
}
