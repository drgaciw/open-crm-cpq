package com.opencrm.contract.workqueue;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-597 RBAC rules for {@code /api/v1/lifecycle-changes/**} using the existing ADR-016
 * 5-role Entra catalog on the single baseline security filter chain.
 */
@Configuration(proxyBeanMethods = false)
class LifecycleWorkQueueSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer lifecycleWorkQueueSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.GET, LifecycleWorkQueueController.PATH)
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.PUT, LifecycleWorkQueueController.PATH + "/*/assignment")
                .hasAnyAuthority(commercial)
                .requestMatchers(LifecycleWorkQueueController.PATH, LifecycleWorkQueueController.PATH + "/**")
                .hasAuthority(admin);
    }
}
