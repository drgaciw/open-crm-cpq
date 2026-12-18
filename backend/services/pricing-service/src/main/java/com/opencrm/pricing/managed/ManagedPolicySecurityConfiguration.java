package com.opencrm.pricing.managed;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/**
 * JWT-mode gate for managed rule sets. DealDesk, CFO, and Admin may reach the API; the registry still checks which
 * of those roles may draft, approve, or publish. Dev mode continues to permit the chain and the registry stays closed
 * without a human token.
 */
@Configuration(proxyBeanMethods = false)
class ManagedPolicySecurityConfiguration {

    // Spring Security uses the first matching route. This narrower path must precede
    // PricingRoleSecurityConfiguration's Admin-only /rule-sets/** write matcher.
    @Bean
    @Order(0)
    OpenCrmSecurityCustomizer managedPolicyRoles() {
        String dealDesk = EntraRoleAuthorities.authorityFor(ManagedPolicyAuth.AUTHOR_ROLE);
        String cfo = EntraRoleAuthorities.authorityFor(ManagedPolicyAuth.APPROVER_ROLE);
        String admin = EntraRoleAuthorities.authorityFor(ManagedPolicyAuth.PUBLISHER_ROLE);
        return rules -> rules.requestMatchers(ManagedPolicyController.PATH, ManagedPolicyController.PATH + "/**")
                .hasAnyAuthority(dealDesk, cfo, admin);
    }
}
