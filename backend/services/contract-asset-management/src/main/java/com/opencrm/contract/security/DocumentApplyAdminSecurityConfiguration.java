package com.opencrm.contract.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * DRG-628 fail-closed {@code Admin} security gate for the role-gated Admin/Ops S4 apply endpoint
 * ({@code /api/v1/contracts/amendments/*:apply}). Leaves {@code /internal/v1/amendments/*:apply}
 * strictly on {@code Internal.Invoke}.
 */
@Configuration(proxyBeanMethods = false)
public class DocumentApplyAdminSecurityConfiguration {

    public static final String ROLE = "Admin";

    @Bean
    OpenCrmSecurityCustomizer documentApplyAdminOnly() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules
                .requestMatchers("/api/v1/contracts/amendments/*:apply")
                .hasAuthority(authority);
    }
}
