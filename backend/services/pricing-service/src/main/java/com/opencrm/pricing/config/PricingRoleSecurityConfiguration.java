package com.opencrm.pricing.config;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-963: role rules for pricing routes that needed only authentication. Existing ADR-016 app roles only; the
 * mapping is a proposal pending owner decision. Access control here is by role alone: no account or owner scoping.
 * In {@code dev} mode the chain permits everything, as for every other API.
 *
 * <ul>
 *   <li><b>Execution</b> (execute, price-lines, audit, waterfall, contracted-price resolve, and the DRG-974
 *       continuation evaluate, which quote-service calls with the relayed user token): {@code CPQ.User},
 *       {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}, and {@code Internal.Invoke}. quote-service
 *       relays the user's token and falls back to its own service token when no user is on the thread, so service
 *       tokens must pass here.</li>
 *   <li><b>Customer reads</b>: the five commercial roles.</li>
 *   <li><b>Rule and rule-set reads</b> (discount logic): {@code DealDesk}, {@code SalesVP}, {@code CFO},
 *       {@code Admin}.</li>
 *   <li><b>Administration writes</b> (customers, rules, rule sets, currency rates, guidance bands, procedures):
 *       {@code Admin}, as for cost basis and contracted-price recording.</li>
 * </ul>
 * Simulation (simulate, simulate/bulk), guidance-band resolve, currency-rate reads and procedure reads stay
 * authenticated-only; simulation is an open owner decision. Admin matchers are method-less, with explicit GET carve-outs.
 * The existing matchers (cost basis, traces, optimization, contracted-price POST) cover disjoint paths or methods.
 */
@Configuration(proxyBeanMethods = false)
class PricingRoleSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String[] APPROVAL_TIERS_AND_ADMIN = {"DealDesk", "SalesVP", "CFO", ADMIN};
    private static final String INTERNAL = "Internal.Invoke";

    @Bean
    OpenCrmSecurityCustomizer pricingRoleRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] execution = authorities(Stream.concat(Stream.of(COMMERCIAL), Stream.of(INTERNAL)));
        String[] commercial = authorities(Stream.of(COMMERCIAL));
        String[] tiers = authorities(Stream.of(APPROVAL_TIERS_AND_ADMIN));
        return rules -> rules
                .requestMatchers("/api/v1/pricing/execute", "/api/v1/pricing/execute/**",
                        "/api/v1/pricing/price-lines", "/api/v1/pricing/price-lines/**",
                        "/api/v1/pricing/audit/**", "/api/v1/pricing/waterfall/**",
                        "/api/v1/pricing/continuation", "/api/v1/pricing/continuation/**")
                .hasAnyAuthority(execution)
                .requestMatchers(HttpMethod.POST, "/api/v1/pricing/contracted-prices/**")
                .hasAuthority(admin)
                .requestMatchers("/api/v1/pricing/contracted-prices/resolve", "/api/v1/pricing/contracted-prices/resolve/**")
                .hasAnyAuthority(execution)
                .requestMatchers(HttpMethod.GET, "/api/v1/pricing-customers", "/api/v1/pricing-customers/**")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET, "/api/v1/rules/**", "/api/v1/rule-sets", "/api/v1/rule-sets/**")
                .hasAnyAuthority(tiers)
                .requestMatchers("/api/v1/pricing-customers", "/api/v1/pricing-customers/**",
                        "/api/v1/rules", "/api/v1/rules/**", "/api/v1/rule-sets", "/api/v1/rule-sets/**")
                .hasAuthority(admin)
                .requestMatchers(HttpMethod.GET, "/api/v1/pricing/currency-rates",
                        "/api/v1/pricing/guidance-bands/resolve", "/api/v1/pricing/procedures/**")
                .authenticated()
                .requestMatchers("/api/v1/pricing/currency-rates", "/api/v1/pricing/currency-rates/**",
                        "/api/v1/pricing/guidance-bands", "/api/v1/pricing/guidance-bands/**",
                        "/api/v1/pricing/procedures", "/api/v1/pricing/procedures/**")
                .hasAuthority(admin);
    }

    private static String[] authorities(Stream<String> roles) {
        return roles.map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
    }
}
