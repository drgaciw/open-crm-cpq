package com.opencrm.document.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-959: role rules for the clause library write routes. Existing ADR-016 app roles only; the mapping is a
 * proposal pending owner decision. Access control is by role alone, with the existing tenant scoping unchanged; there
 * is no account or owner scoping. In {@code dev} mode the chain permits everything, as for every other API.
 *
 * <ul>
 *   <li><b>Add and revise</b> (authoring legal text): {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 *   <li><b>Approve and retire</b> (decides what wins selection): {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 * </ul>
 * Service tokens ({@code Internal.Invoke}) are refused: nothing calls these routes service to service. The two reads
 * ({@code GET} list and get) and the {@code POST /select} preview stay authenticated-only; every other path under the
 * clause base needs an author role, whatever the verb.
 */
@Configuration(proxyBeanMethods = false)
class ClauseSecurityConfiguration {

    private static final String BASE = "/api/v1/documents/clauses";
    private static final String[] AUTHORS = {"DealDesk", "SalesVP", "CFO", "Admin"};
    private static final String[] APPROVERS = {"SalesVP", "CFO", "Admin"};

    @Bean
    OpenCrmSecurityCustomizer clauseRoleRules() {
        String[] authors = authorities(AUTHORS);
        String[] approvers = authorities(APPROVERS);
        // Order matters: first match wins. Matchers are method-less so no verb or trailing-slash variant slips past;
        // anything under the clause base that is not an explicit read carve-out needs an author role (fail closed).
        return rules -> rules
                .requestMatchers(BASE + "/versions/*/approve/**", BASE + "/versions/*/retire/**")
                .hasAnyAuthority(approvers)
                .requestMatchers(HttpMethod.GET, BASE, BASE + "/versions/*")
                .authenticated()
                .requestMatchers(HttpMethod.POST, BASE + "/select")
                .authenticated()
                .requestMatchers(BASE, BASE + "/**")
                .hasAnyAuthority(authors);
    }

    private static String[] authorities(String[] roles) {
        String[] out = new String[roles.length];
        for (int i = 0; i < roles.length; i++) {
            out[i] = EntraRoleAuthorities.authorityFor(roles[i]);
        }
        return out;
    }
}
