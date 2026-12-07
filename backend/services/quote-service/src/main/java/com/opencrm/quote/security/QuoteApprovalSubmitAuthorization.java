package com.opencrm.quote.security;

import com.opencrm.quote.lifecycle.LifecycleAuthority;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-980: who may submit a quote for approval. approval-routing used to check the seller's role on the relayed token;
 * it now accepts only quote-service's own token, so the check lives here, in the chain, before the body is bound.
 * The set is the closed one that guards every other commercial quote write ({@link LifecycleAuthority#ALLOWED}):
 * {@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}. {@code Admin} and a missing or unknown role are
 * refused. The tenant is checked in the quote lookup (another tenant's quote is 404).
 */
@Configuration
public class QuoteApprovalSubmitAuthorization {

    @Bean
    OpenCrmSecurityCustomizer quoteApprovalSubmitters() {
        return rules -> rules
                .requestMatchers(HttpMethod.POST, "/api/v1/quotes/*/approvals", "/api/v1/quotes/*/approvals/matrix")
                .hasAnyAuthority(LifecycleAuthority.ALLOWED.toArray(String[]::new))
                // the case comment keeps its previous access; approval-routing enforces the tier role
                .requestMatchers(HttpMethod.POST, "/api/v1/quotes/*/approvals/*/comments")
                .authenticated()
                // any other POST under a quote's approvals (slashed forms of the submit paths included) has no rule
                .requestMatchers(HttpMethod.POST, "/api/v1/quotes/*/approvals/**")
                .denyAll();
    }
}
