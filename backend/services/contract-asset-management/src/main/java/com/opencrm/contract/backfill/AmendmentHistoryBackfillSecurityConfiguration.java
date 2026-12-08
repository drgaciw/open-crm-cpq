package com.opencrm.contract.backfill;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * DRG-566 RBAC rules for {@code /api/v1/contracts/admin/history-backfill/**} (ADR-016):
 * strictly {@code Admin}-only on every endpoint on the single baseline filter chain.
 */
@Configuration(proxyBeanMethods = false)
class AmendmentHistoryBackfillSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String BASE_PATH = AmendmentHistoryBackfillController.BASE_PATH;

    @Bean
    OpenCrmSecurityCustomizer amendmentHistoryBackfillSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        return rules -> rules
                .requestMatchers(BASE_PATH, BASE_PATH + "/**")
                .hasAuthority(admin);
    }
}
