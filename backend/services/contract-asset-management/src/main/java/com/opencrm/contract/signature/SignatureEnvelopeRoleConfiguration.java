package com.opencrm.contract.signature;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.stream.Stream;

/**
 * DRG-959 (AC-3): role rules for envelope send, void and get, which needed only authentication. Existing ADR-016 app
 * roles only; the mapping is a proposal pending owner decision. Role plus tenant, no account scoping. In {@code dev}
 * mode the chain permits everything, as for every other API.
 *
 * <ul>
 *   <li><b>Send and get</b>: {@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 *   <li><b>Void</b>: {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 * </ul>
 * The matchers carry no HTTP method on purpose: a method-specific rule would let HEAD, PUT or a trailing-slash path
 * past the gate. A method the controller does not map answers 405 after the role check.
 * The provider webhook ({@code /{id}/webhooks/**}) is not covered here: it stays an {@code Internal.Invoke} service
 * route ({@link SignatureWebhookSecurityConfiguration}, DRG-959 webhook gate).
 */
@Configuration(proxyBeanMethods = false)
class SignatureEnvelopeRoleConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String[] TIERS_AND_ADMIN = {"DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer signatureEnvelopeRoles() {
        String[] commercial = authorities(COMMERCIAL);
        String[] tiers = authorities(TIERS_AND_ADMIN);
        return rules -> rules
                .requestMatchers("/api/v1/signature-envelopes/*/void", "/api/v1/signature-envelopes/*/void/")
                .hasAnyAuthority(tiers)
                .requestMatchers("/api/v1/signature-envelopes", "/api/v1/signature-envelopes/",
                        "/api/v1/signature-envelopes/*", "/api/v1/signature-envelopes/*/")
                .hasAnyAuthority(commercial);
    }

    private static String[] authorities(String[] roles) {
        return Stream.of(roles).map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
    }
}
