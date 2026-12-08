package com.opencrm.contract.migrationphase;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * DRG-598 RBAC rules for {@code /api/v1/contracts/admin/migration-phases/**} (ADR-016):
 * strictly {@code Admin}-only on the single baseline security filter chain.
 */
@Configuration(proxyBeanMethods = false)
class MigrationPhaseSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String BASE_PATH = MigrationPhaseManifestController.BASE_PATH;

    @Bean
    OpenCrmSecurityCustomizer migrationPhaseSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        return rules -> rules
                .requestMatchers(BASE_PATH, BASE_PATH + "/**")
                .hasAuthority(admin);
    }
}
