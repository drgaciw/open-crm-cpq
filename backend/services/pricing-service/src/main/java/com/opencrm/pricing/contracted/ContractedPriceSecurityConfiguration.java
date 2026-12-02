package com.opencrm.pricing.contracted;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * Recording a contracted price changes what an account pays, so it needs the ADR-016 app role {@code Admin}
 * ({@code ROLE_ADMIN}). Only {@code POST} is restricted: reading a contracted price stays with the baseline chain
 * (any authenticated caller). As for other APIs, {@code dev} mode permits everything.
 */
@Configuration(proxyBeanMethods = false)
class ContractedPriceSecurityConfiguration {

    static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer contractedPriceRecordingAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules
                .requestMatchers(HttpMethod.POST, ContractedPriceController.PATH + "/**")
                .hasAuthority(authority);
    }
}
