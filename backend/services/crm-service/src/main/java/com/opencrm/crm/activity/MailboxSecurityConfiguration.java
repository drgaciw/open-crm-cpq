package com.opencrm.crm.activity;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.stream.Stream;

/**
 * DRG-521 / DRG-522 RBAC rules for {@code /api/v1/mailbox/**}, mounted onto the single ADR-016
 * security filter chain via {@link OpenCrmSecurityCustomizer}.
 *
 * <p>Commercial CRM roles ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin})
 * may manage their own per-user mailbox connections, sync, body sharing, and contact capture suggestions.
 * Ownership and tenant scoping are enforced inside the service layer.
 */
@Configuration(proxyBeanMethods = false)
class MailboxSecurityConfiguration {

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};

    @Bean
    OpenCrmSecurityCustomizer mailboxRoleRules() {
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        return rules -> rules
                .requestMatchers(MailboxController.PATH, MailboxController.PATH + "/**")
                .hasAnyAuthority(commercial);
    }
}
