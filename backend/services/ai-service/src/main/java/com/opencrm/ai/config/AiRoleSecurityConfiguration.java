package com.opencrm.ai.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-964: role rules for ai-service routes that needed only authentication. Existing ADR-016 app roles only; the
 * mapping is a proposal pending owner decision. Access control here is by role alone: no account or owner scoping.
 * In {@code dev} mode the chain permits everything, as for every other API.
 *
 * <ul>
 *   <li><b>Run ledger</b> ({@code /api/v1/ai/runs/**}, all methods): {@code Admin} and {@code Internal.Invoke}.</li>
 *   <li><b>Usage totals</b> ({@code /api/v1/ai/usage}): {@code DealDesk}, {@code SalesVP}, {@code CFO},
 *       {@code Admin} and {@code Internal.Invoke}.</li>
 *   <li><b>Agent and orchestration invoke and stream</b> (any method other than the GET listings): {@code CPQ.User}, {@code DealDesk},
 *       {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 *   <li><b>Selling profile</b>: reads by the same commercial roles; PUT and ingest-url by {@code Admin} only.
 *       The controller's own check is aligned to {@code Admin} ({@code WorkspaceAdmin} is not a registered role).</li>
 * </ul>
 * Agent and workflow listings are unchanged (authenticated only).
 */
@Configuration(proxyBeanMethods = false)
class AiRoleSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String INTERNAL = "Internal.Invoke";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String[] USAGE_ROLES = {"DealDesk", "SalesVP", "CFO", ADMIN, INTERNAL};
    private static final String[] LEDGER_ROLES = {ADMIN, INTERNAL};
    private static final String[] DECISION_AUTHORS = {"DealDesk", ADMIN};
    private static final String[] DECISION_APPROVERS = {"DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer aiRoleRules() {
        String[] ledger = authorities(LEDGER_ROLES);
        String[] usage = authorities(USAGE_ROLES);
        String[] commercial = authorities(COMMERCIAL);
        String[] decisionAuthors = authorities(DECISION_AUTHORS);
        String[] decisionApprovers = authorities(DECISION_APPROVERS);
        return rules -> rules
                .requestMatchers("/api/v1/ai/runs", "/api/v1/ai/runs/**")
                .hasAnyAuthority(ledger)
                .requestMatchers("/api/v1/ai/usage", "/api/v1/ai/usage/**")
                .hasAnyAuthority(usage)
                .requestMatchers(HttpMethod.GET, "/api/v1/ai/selling-profile")
                .hasAnyAuthority(commercial)
                .requestMatchers("/api/v1/ai/selling-profile", "/api/v1/ai/selling-profile/**")
                .hasAuthority(EntraRoleAuthorities.authorityFor(ADMIN))
                .requestMatchers(HttpMethod.GET, "/api/v1/ai/agents", "/api/v1/ai/orchestrations")
                .authenticated()
                .requestMatchers("/api/v1/ai/enrichment/internal", "/api/v1/ai/enrichment/internal/**")
                .hasAuthority(EntraRoleAuthorities.authorityFor(INTERNAL))
                .requestMatchers(HttpMethod.GET, "/api/v1/ai/decisions/rubrics/*")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST, "/api/v1/ai/decisions/evaluate")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST, "/api/v1/ai/decisions/rubrics/*/approve")
                .hasAnyAuthority(decisionApprovers)
                .requestMatchers("/api/v1/ai/decisions", "/api/v1/ai/decisions/**")
                .hasAnyAuthority(decisionAuthors)
                .requestMatchers("/api/v1/ai/agents", "/api/v1/ai/agents/**",
                        "/api/v1/ai/orchestrations", "/api/v1/ai/orchestrations/**",
                        "/api/v1/ai/enrichment", "/api/v1/ai/enrichment/**")
                .hasAnyAuthority(commercial);
    }

    private static String[] authorities(String[] roles) {
        return Stream.of(roles).map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
    }
}
