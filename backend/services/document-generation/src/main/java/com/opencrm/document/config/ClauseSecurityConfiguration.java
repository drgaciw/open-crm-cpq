package com.opencrm.document.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * DRG-959: role rules for the clause library write routes. Existing ADR-016 app roles only; the mapping is a
 * proposal pending owner decision. Access control is by role alone, with the existing tenant scoping unchanged; there
 * is no account or owner scoping. In {@code dev} mode the chain permits everything, as for every other API.
 *
 * <ul>
 *   <li><b>Add and revise</b> (authoring legal text): {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 *   <li><b>Approve and retire</b> (decides what wins selection): {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 * </ul>
 * Service tokens ({@code Internal.Invoke}) are refused: nothing calls these routes service to service. Reads and the
 * {@code /select} preview stay authenticated-only.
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
        return rules -> rules
                .requestMatchers(org.springframework.http.HttpMethod.POST, BASE, BASE + "/*/versions")
                .hasAnyAuthority(authors)
                .requestMatchers(org.springframework.http.HttpMethod.POST,
                        BASE + "/versions/*/approve", BASE + "/versions/*/retire")
                .hasAnyAuthority(approvers);
    }

    private static String[] authorities(String[] roles) {
        String[] out = new String[roles.length];
        for (int i = 0; i < roles.length; i++) {
            out[i] = EntraRoleAuthorities.authorityFor(roles[i]);
        }
        return out;
    }
}
