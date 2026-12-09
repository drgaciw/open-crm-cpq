package com.opencrm.approval.amendment;

import com.opencrm.approval.config.ApprovalDeciders;
import com.opencrm.approval.config.ApprovalSubmitters;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;

/**
 * DRG-560 / DRG-1036 RBAC rules strictly for {@code /api/v1/amendment-approvals/**} (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /api/v1/amendment-approvals/evaluate-and-submit} and
 *       {@code POST /api/v1/amendment-approvals/supersede-pending}: allowlisted
 *       {@code Internal.Invoke} services via {@link ApprovalSubmitters}.</li>
 *   <li>{@code POST /api/v1/amendment-approvals/{id}/approve}, {@code /reject}, and
 *       {@code GET /quote/{quoteId}}: dedicated fail-closed allowlisted {@code Internal.Invoke}
 *       deciders via {@link ApprovalDeciders} (strictly separate from {@link ApprovalSubmitters}).
 *       A person's token is refused. The quote-service BFF is that caller.</li>
 *   <li>Catch-all {@code /api/v1/amendment-approvals/**}: {@code denyAll()}.</li>
 * </ul>
 *
 * <p>Leaves {@code /api/v1/approvals/**} completely untouched.</p>
 */
@Configuration(proxyBeanMethods = false)
class AmendmentApprovalSecurityConfiguration {

    @Bean
    OpenCrmSecurityCustomizer amendmentApprovalSecurityRules(
            ApprovalSubmitters submitters,
            ApprovalDeciders deciders) {
        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        AmendmentApprovalController.PATH + "/evaluate-and-submit",
                        AmendmentApprovalController.PATH + "/supersede-pending")
                .access((authentication, context) -> new AuthorizationDecision(submitters.permits(authentication.get())))
                .requestMatchers(HttpMethod.POST,
                        AmendmentApprovalController.PATH + "/*/approve",
                        AmendmentApprovalController.PATH + "/*/reject")
                .access((authentication, context) -> new AuthorizationDecision(deciders.permits(authentication.get())))
                .requestMatchers(HttpMethod.GET,
                        AmendmentApprovalController.PATH + "/quote/*")
                .access((authentication, context) -> new AuthorizationDecision(deciders.permits(authentication.get())))
                .requestMatchers(AmendmentApprovalController.PATH, AmendmentApprovalController.PATH + "/**")
                .denyAll();
    }
}
