package com.opencrm.crm.deal.registration;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-498 / BC-16-03 fail-closed RBAC rules for {@code /api/v1/deal-registrations/**}
 * mounted onto the single ADR-016 security filter chain via {@link OpenCrmSecurityCustomizer}.
 *
 * <ul>
 *   <li>{@code POST /api/v1/deal-registrations/{id}/approve} and {@code /reject}: channel/deal-desk approver roles
 *       ({@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}). {@code CPQ.User} is refused (403).</li>
 *   <li>{@code POST /api/v1/deal-registrations}, {@code GET /api/v1/deal-registrations}, and
 *       {@code GET /api/v1/deal-registrations/{id}}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>All other verbs/paths under {@code /api/v1/deal-registrations/**}: denied fail-closed.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class DealRegistrationSecurityConfiguration {

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};
    private static final String[] APPROVERS = {"DealDesk", "SalesVP", "CFO", "Admin"};

    @Bean
    OpenCrmSecurityCustomizer dealRegistrationRoleRules() {
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        String[] approvers = Stream.of(APPROVERS)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        DealRegistrationController.PATH + "/*/approve",
                        DealRegistrationController.PATH + "/*/reject")
                .hasAnyAuthority(approvers)
                .requestMatchers(HttpMethod.POST, DealRegistrationController.PATH)
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET,
                        DealRegistrationController.PATH,
                        DealRegistrationController.PATH + "/*")
                .hasAnyAuthority(commercial)
                .requestMatchers(DealRegistrationController.PATH, DealRegistrationController.PATH + "/**")
                .denyAll();
    }
}
