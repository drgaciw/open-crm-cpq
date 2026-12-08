package com.opencrm.approval.amendment;

import com.opencrm.approval.config.ApprovalSubmitters;
import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;

import java.util.stream.Stream;

/**
 * DRG-560 RBAC rules strictly for {@code /api/v1/amendment-approvals/**} (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /api/v1/amendment-approvals/evaluate-and-submit} and
 *       {@code POST /api/v1/amendment-approvals/supersede-pending}: allowlisted
 *       {@code Internal.Invoke} services via {@link ApprovalSubmitters}.</li>
 *   <li>{@code POST /api/v1/amendment-approvals/{id}/approve} and {@code /reject}:
 *       approval tiers ({@code DealDesk}, {@code SalesVP}, {@code CFO}).</li>
 *   <li>{@code GET /api/v1/amendment-approvals/quote/{quoteId}}: commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}) and {@code Internal.Invoke}.</li>
 *   <li>Catch-all {@code /api/v1/amendment-approvals/**}: {@code denyAll()}.</li>
 * </ul>
 *
 * <p>Leaves {@code /api/v1/approvals/**} completely untouched.</p>
 */
@Configuration(proxyBeanMethods = false)
class AmendmentApprovalSecurityConfiguration {

    private static final String INTERNAL = "Internal.Invoke";
    private static final String[] TIERS = {"DealDesk", "SalesVP", "CFO"};

    @Bean
    OpenCrmSecurityCustomizer amendmentApprovalSecurityRules(ApprovalSubmitters submitters) {
        String[] tiers = authorities(Stream.of(TIERS));
        String[] commercialAndService = authorities(Stream.concat(Stream.of("CPQ.User", INTERNAL), Stream.of(TIERS)));

        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        AmendmentApprovalController.PATH + "/evaluate-and-submit",
                        AmendmentApprovalController.PATH + "/supersede-pending")
                .access((authentication, context) -> new AuthorizationDecision(submitters.permits(authentication.get())))
                .requestMatchers(HttpMethod.POST,
                        AmendmentApprovalController.PATH + "/*/approve",
                        AmendmentApprovalController.PATH + "/*/reject")
                .hasAnyAuthority(tiers)
                .requestMatchers(HttpMethod.GET,
                        AmendmentApprovalController.PATH + "/quote/*")
                .hasAnyAuthority(commercialAndService)
                .requestMatchers(AmendmentApprovalController.PATH, AmendmentApprovalController.PATH + "/**")
                .denyAll();
    }

    private static String[] authorities(Stream<String> roles) {
        return roles.map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
    }
}
