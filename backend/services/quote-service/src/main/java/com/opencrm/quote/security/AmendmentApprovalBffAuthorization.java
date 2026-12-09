package com.opencrm.quote.security;

import com.opencrm.quote.lifecycle.LifecycleAuthority;
import com.opencrm.quote.quote.ReviewAuthority;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * Who may use the amendment-approval BFF. Listing is a commercial read. A decision needs a review role.
 * The tier check for the row is in {@code AmendmentApprovalBff}. approval-routing still refuses the requester.
 */
@Configuration
public class AmendmentApprovalBffAuthorization {

    @Bean
    OpenCrmSecurityCustomizer amendmentApprovalBffRules() {
        return rules -> rules
                .requestMatchers(HttpMethod.GET, "/api/v1/quotes/*/amendment-approvals")
                .hasAnyAuthority(LifecycleAuthority.ALLOWED.toArray(String[]::new))
                .requestMatchers(HttpMethod.POST,
                        "/api/v1/quotes/*/amendment-approvals/*/approve",
                        "/api/v1/quotes/*/amendment-approvals/*/reject")
                .hasAnyAuthority(ReviewAuthority.REVIEWERS.toArray(String[]::new))
                .requestMatchers("/api/v1/quotes/*/amendment-approvals", "/api/v1/quotes/*/amendment-approvals/**")
                .denyAll();
    }
}
