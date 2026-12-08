package com.opencrm.contract.renewalsettings;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-596 RBAC rules for {@code /api/v1/contracts/{contractId}/renewal-settings/**} (ADR-016):
 * <ul>
 *   <li>{@code GET}, {@code GET /audit}, {@code POST /kickoff-eligibility}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>{@code PUT} and all other methods: {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class RenewalAutomationSettingsSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String SETTINGS_PATTERN = "/api/v1/contracts/*/renewal-settings";

    @Bean
    OpenCrmSecurityCustomizer renewalAutomationSettingsSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.GET, SETTINGS_PATTERN, SETTINGS_PATTERN + "/audit")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST, SETTINGS_PATTERN + "/kickoff-eligibility")
                .hasAnyAuthority(commercial)
                .requestMatchers(SETTINGS_PATTERN, SETTINGS_PATTERN + "/**")
                .hasAuthority(admin);
    }
}
