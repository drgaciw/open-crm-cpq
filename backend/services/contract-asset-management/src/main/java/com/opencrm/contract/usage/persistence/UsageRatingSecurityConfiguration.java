package com.opencrm.contract.usage.persistence;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-471 / DRG-569 RBAC gate for {@code /api/v1/contracts/usage-rating/**} (ADR-016):
 * <ul>
 *   <li>Reads &amp; dry-run previews ({@code GET /summary}, {@code GET /rated/**}, {@code POST /true-up/preview}):
 *       commercial roles ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>Writes ({@code POST /rate}, {@code POST /true-up}) and catch-all methods: {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class UsageRatingSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer usageRatingSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.GET,
                        UsageRatingController.BASE_PATH + "/summary",
                        UsageRatingController.BASE_PATH + "/rated/**")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.POST,
                        UsageRatingController.BASE_PATH + "/true-up/preview")
                .hasAnyAuthority(commercial)
                .requestMatchers(
                        UsageRatingController.BASE_PATH,
                        UsageRatingController.BASE_PATH + "/**")
                .hasAuthority(admin);
    }
}
