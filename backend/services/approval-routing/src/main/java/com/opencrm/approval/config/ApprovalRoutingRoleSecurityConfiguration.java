package com.opencrm.approval.config;

import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import com.opencrm.security.web.OpenCrmSecurityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.stream.Stream;

/**
 * DRG-960: role rules for approval-routing routes that needed only authentication. Existing ADR-016 app roles only;
 * the mapping is a proposal pending owner decision. Access control is by role alone (no account or owner scoping).
 * In {@code dev} mode the chain permits everything, as for every other API. The sets mirror what the services already
 * enforce, so the chain refuses earlier and never widens a service rule.
 *
 * <ul>
 *   <li><b>Policy writes</b> (define, deprecate): {@code Admin}.</li>
 *   <li><b>Policy reads</b>: {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 *   <li><b>Evaluate</b>: {@code CPQ.User}, the three approval tiers and {@code Internal.Invoke}. quote-service
 *       evaluates on the seller's relayed token and falls back to its own service token when no user is on the
 *       thread; the service still refuses a non-user with {@code ACTOR_REQUIRED}.</li>
 *   <li><b>Approval reads</b>: {@code CPQ.User} and the three approval tiers, plus {@code Internal.Invoke}
 *       for the same relay fallback.</li>
 *   <li><b>Submit and matrix submit (DRG-980)</b>: {@code Internal.Invoke} and an allowlisted client id only
 *       ({@link ApprovalSubmitters}). A person's token is refused here, before the body is read; quote-service
 *       submits with its own token and names the asking person in the body.</li>
 *   <li><b>Matrix define and read</b>: tiers and {@code Admin}.</li>
 *   <li><b>Decide, escalate, history, comments, inbox, policy exceptions</b>: {@code DealDesk}, {@code SalesVP},
 *       {@code CFO}.</li>
 * </ul>
 * Matchers are method-less where a path has mixed methods, with explicit GET carve-outs placed first, and every
 * controller prefix ends with a catch-all {@code denyAll()}, so a new route is refused until it gets a rule.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ApprovalSubmitterProperties.class, ApprovalDeciderProperties.class})
class ApprovalRoutingRoleSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String INTERNAL = "Internal.Invoke";
    private static final String[] TIERS = {"DealDesk", "SalesVP", "CFO"};

    @Bean
    ApprovalSubmitters approvalSubmitters(ApprovalSubmitterProperties properties,
                                          OpenCrmSecurityProperties securityProperties, Environment environment) {
        return new ApprovalSubmitters(properties, securityProperties, environment);
    }

    @Bean
    ApprovalDeciders approvalDeciders(ApprovalDeciderProperties properties,
                                      OpenCrmSecurityProperties securityProperties, Environment environment) {
        return new ApprovalDeciders(properties, securityProperties, environment);
    }

    @Bean
    OpenCrmSecurityCustomizer approvalRoutingRoleRules(ApprovalSubmitters submitters) {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String internalAuthority = EntraRoleAuthorities.authorityFor(INTERNAL);
        String[] tiers = authorities(Stream.of(TIERS));
        String[] tiersAndAdmin = authorities(Stream.concat(Stream.of(TIERS), Stream.of(ADMIN)));
        String[] decisionInboxRoles = authorities(Stream.concat(Stream.of("CPQ.User"), Stream.of(TIERS)));
        String[] submittersAndService = authorities(Stream.concat(Stream.of("CPQ.User", INTERNAL), Stream.of(TIERS)));
        return rules -> rules
                // commercial policies
                .requestMatchers(HttpMethod.POST, "/api/v1/commercial-policies/evaluate")
                .hasAnyAuthority(submittersAndService)
                .requestMatchers(HttpMethod.GET, "/api/v1/commercial-policies", "/api/v1/commercial-policies/*")
                .hasAnyAuthority(tiersAndAdmin)
                .requestMatchers(HttpMethod.POST, "/api/v1/commercial-policies", "/api/v1/commercial-policies/*/deprecate")
                .hasAuthority(admin)
                .requestMatchers("/api/v1/commercial-policies", "/api/v1/commercial-policies/**")
                .denyAll()
                // policy exceptions
                .requestMatchers(HttpMethod.POST, "/api/v1/policy-exceptions")
                .hasAnyAuthority(tiers)
                .requestMatchers("/api/v1/policy-exceptions", "/api/v1/policy-exceptions/**")
                .denyAll()
                // approval matrix, matrix submit, inbox
                .requestMatchers("/api/v1/approvals/matrices", "/api/v1/approvals/matrices/**")
                .hasAnyAuthority(tiersAndAdmin)
                .requestMatchers(HttpMethod.POST, "/api/v1/approvals/matrix-submissions")
                .access((authentication, _) -> new AuthorizationDecision(submitters.permits(authentication.get())))
                .requestMatchers("/api/v1/approvals/matrix-submissions", "/api/v1/approvals/matrix-submissions/**")
                .denyAll()
                .requestMatchers("/api/v1/approvals/inbox", "/api/v1/approvals/inbox/**")
                .hasAnyAuthority(tiers)
                // history, comments and decisions: the deal-desk deciders
                .requestMatchers("/api/v1/approvals/quote/*/history", "/api/v1/approvals/*/history",
                        "/api/v1/approvals/*/comments", "/api/v1/approvals/*/approve",
                        "/api/v1/approvals/*/reject", "/api/v1/approvals/*/escalate")
                .hasAnyAuthority(tiers)
                // Only the allowlisted quote service may ask for a pool decision, with its own app token.
                .requestMatchers(HttpMethod.POST, "/api/v1/approvals/internal/pool-evaluation")
                .access((authentication, _) -> new AuthorizationDecision(
                        isInternalServiceCaller(authentication.get(), internalAuthority)
                                && submitters.permits(authentication.get())))
                // internal approval reference verification (DRG-1007): Internal.Invoke app-only service tokens only
                .requestMatchers(HttpMethod.GET, "/api/v1/approvals/internal/verify")
                .access((authentication, _) -> new AuthorizationDecision(
                        isInternalServiceCaller(authentication.get(), internalAuthority)))
                .requestMatchers("/api/v1/approvals/internal", "/api/v1/approvals/internal/**")
                .denyAll()
                // approval analytics (DRG-501 SLA & escalation metrics, DRG-504 policy compliance reporting)
                .requestMatchers(HttpMethod.GET, "/api/v1/approvals/analytics/sla-metrics",
                        "/api/v1/approvals/analytics/policy-compliance")
                .hasAnyAuthority(tiersAndAdmin)
                .requestMatchers("/api/v1/approvals/analytics", "/api/v1/approvals/analytics/**")
                .denyAll()
                // evidence-based decision inbox (DRG-1074 N6.1..N6.3): sellers (CPQ.User) and approval tiers
                .requestMatchers(HttpMethod.GET, "/api/v1/approvals/decision-inbox", "/api/v1/approvals/decision-inbox/*")
                .hasAnyAuthority(decisionInboxRoles)
                .requestMatchers(HttpMethod.POST, "/api/v1/approvals/decision-inbox/*/actions")
                .hasAnyAuthority(decisionInboxRoles)
                .requestMatchers("/api/v1/approvals/decision-inbox", "/api/v1/approvals/decision-inbox/**")
                .denyAll()
                // submit and reads
                .requestMatchers(HttpMethod.POST, "/api/v1/approvals")
                .access((authentication, _) -> new AuthorizationDecision(submitters.permits(authentication.get())))
                .requestMatchers(HttpMethod.GET, "/api/v1/approvals/pending", "/api/v1/approvals/pending/tier/*",
                        "/api/v1/approvals/quote/*", "/api/v1/approvals/*")
                .hasAnyAuthority(submittersAndService)
                // anything else under the approval prefix has no rule yet
                .requestMatchers("/api/v1/approvals", "/api/v1/approvals/**")
                .denyAll();
    }

    private static boolean isInternalServiceCaller(Authentication authentication, String internalAuthority) {
        if (!(authentication instanceof JwtAuthenticationToken jwtAuth) || !authentication.isAuthenticated()) {
            return false;
        }
        return SecurityUtils.isAppOnly(jwtAuth.getToken())
                && authentication.getAuthorities().stream()
                        .anyMatch(a -> internalAuthority.equals(a.getAuthority()));
    }

    private static String[] authorities(Stream<String> roles) {
        return roles.map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
    }
}
