package com.opencrm.crm.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-961 (slice A): role checks for crm-service routes that needed only authentication. Existing ADR-016 app
 * roles only; the mapping is a proposal pending owner confirmation (docs/security/drg-961-crm-route-role-table.md).
 * Access control is by role alone: no account or owner scoping. In {@code dev} mode the chain permits everything.
 *
 * <ul>
 *   <li><b>Commercial roles</b> ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}):
 *       leads, deals, contacts, organizations, activities, guided sessions, saved views, playbook reads, field
 *       definition reads and record field values, and the fact ledger routes under contacts and organizations.</li>
 *   <li><b>Admin</b>: playbook writes, field-definition administration, territory rules and assignment, and audit
 *       search.</li>
 * </ul>
 * A token with no app role, or only {@code Internal.Invoke}/{@code InstalledBase.Read}, is refused with 403. The
 * held territory, merge, duplicate-candidate, hierarchy, field-definition and saved-view routes get their caller
 * check here; their holds (503) are unchanged and answer only after the role passes. Retention
 * ({@code /api/v1/retention/**}) keeps its own Admin rule and is not matched here. Rules are first-match.
 */
@Configuration(proxyBeanMethods = false)
class CrmSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer crmRoleRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL).map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
        return rules -> rules
                // Admin-only: audit search, territory (held), playbook writes, field-definition administration.
                .requestMatchers("/api/v1/audit-entries", "/api/v1/audit-entries/**").hasAuthority(admin)
                .requestMatchers("/api/v1/organizations/territory-rules", "/api/v1/organizations/territory-rules/**",
                        "/api/v1/organizations/*/territory-assignment").hasAuthority(admin)
                .requestMatchers(HttpMethod.GET, "/api/v1/playbooks", "/api/v1/playbooks/**")
                .hasAnyAuthority(commercial)
                .requestMatchers("/api/v1/playbooks", "/api/v1/playbooks/**").hasAuthority(admin)
                .requestMatchers(HttpMethod.PUT, "/api/v1/field-definitions/*/values").hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.DELETE, "/api/v1/field-definitions/*/values").hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET, "/api/v1/field-definitions", "/api/v1/field-definitions/**")
                .hasAnyAuthority(commercial)
                .requestMatchers("/api/v1/field-definitions", "/api/v1/field-definitions/**").hasAuthority(admin)
                // Commercial roles: the CRM record families.
                .requestMatchers("/api/v1/leads", "/api/v1/leads/**",
                        "/api/v1/deals", "/api/v1/deals/**",
                        "/api/v1/contacts", "/api/v1/contacts/**",
                        "/api/v1/organizations", "/api/v1/organizations/**",
                        "/api/v1/activities", "/api/v1/activities/**",
                        "/api/v1/guided-sessions", "/api/v1/guided-sessions/**",
                        "/api/v1/saved-views", "/api/v1/saved-views/**")
                .hasAnyAuthority(commercial);
    }
}
