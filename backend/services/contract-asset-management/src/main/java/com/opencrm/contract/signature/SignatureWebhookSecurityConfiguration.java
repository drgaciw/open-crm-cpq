package com.opencrm.contract.signature;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * DRG-959. Provider webhooks are machine calls: they need a service token carrying the internal app role
 * ({@code Internal.Invoke}), never a user role. A real provider path would verify the provider's own request
 * signature on top of this once a secret exists (owner decision).
 */
@Configuration(proxyBeanMethods = false)
class SignatureWebhookSecurityConfiguration {

    static final String ROLE = "Internal.Invoke";

    @Bean
    OpenCrmSecurityCustomizer signatureWebhookRules() {
        String authority = EntraRoleAuthorities.authorityFor(ROLE);
        return rules -> rules
                .requestMatchers("/api/v1/signature-envelopes/*/webhooks/**")
                .hasAuthority(authority);
    }
}
