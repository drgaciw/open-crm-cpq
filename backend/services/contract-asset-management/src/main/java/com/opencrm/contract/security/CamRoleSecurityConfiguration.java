package com.opencrm.contract.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-958: role rules for subscription and amendment routes, which needed only authentication. Existing ADR-016 app
 * roles only; the mapping is a proposal pending owner decision. Role plus tenant, no account scoping. In {@code dev}
 * mode the chain permits everything, as for every other API.
 *
 * <ul>
 *   <li><b>Subscription and ramp-schedule reads</b>: {@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO},
 *       {@code Admin}. The ramp-schedule read by id, and GET by subscription number, also admit
 *       {@code Internal.Invoke}: quote-service reads them with its own service token. The by-number
 *       GET is the only extra path; other subscription paths and other methods stay commercial-only.
 *       {@code RampScheduleService.byNumber} still scopes that read to the token tenant.</li>
 *   <li><b>Activate, suspend, cancel</b>: {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 *   <li><b>Amendment read, create, revise, submit, withdraw, send for signature</b>: the five commercial roles.</li>
 *   <li><b>Amendment record-approval, accept, execute</b>: {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}.</li>
 * </ul>
 * The internal ramp read ({@code /internal/**}) keeps the baseline {@code Internal.Invoke} rule.
 */
@Configuration(proxyBeanMethods = false)
class CamRoleSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String[] TIERS_AND_ADMIN = {"DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String INTERNAL = "Internal.Invoke";

    @Bean
    OpenCrmSecurityCustomizer camSubscriptionAndAmendmentRoles() {
        String[] commercial = authorities(Stream.of(COMMERCIAL));
        String[] tiers = authorities(Stream.of(TIERS_AND_ADMIN));
        String[] commercialAndInternal = authorities(Stream.concat(Stream.of(COMMERCIAL), Stream.of(INTERNAL)));
        // First match wins: method-specific carve-outs first, then method-less path rules, so HEAD, PUT, DELETE and
        // a trailing slash meet the same role rule as the mapped method. Each subtree ends in a method-less catch-all
        // (/**), so a route added later is gated by default.
        return rules -> rules
                .requestMatchers("/api/v1/subscriptions/*/activate", "/api/v1/subscriptions/*/suspend",
                        "/api/v1/subscriptions/*/cancel")
                .hasAnyAuthority(tiers)
                .requestMatchers(HttpMethod.GET, "/api/v1/subscriptions/*/ramp-schedule")
                .hasAnyAuthority(commercialAndInternal)
                .requestMatchers(HttpMethod.GET, "/api/v1/subscriptions/by-number/*/ramp-schedule")
                .hasAnyAuthority(commercialAndInternal)
                .requestMatchers("/api/v1/subscriptions", "/api/v1/subscriptions/**")
                .hasAnyAuthority(commercial)
                .requestMatchers("/api/v1/amendments/*:record-approval", "/api/v1/amendments/*:accept",
                        "/api/v1/amendments/*:execute")
                .hasAnyAuthority(tiers)
                .requestMatchers("/api/v1/amendments", "/api/v1/amendments/**", "/api/v1/contracts/*/amendments",
                        "/api/v1/contracts/*/amendments/**")
                .hasAnyAuthority(commercial);
    }

    private static String[] authorities(Stream<String> roles) {
        return roles.map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
    }
}
