package com.opencrm.contract.surrender;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-574 RBAC rules for {@code /api/v1/contracts/licence-surrenders/**} (ADR-016).
 *
 * <ul>
 *   <li>{@code POST /schedule}, {@code POST /{id}/confirm-revocation}, and {@code GET /{id}}:
 *       commercial roles ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}).</li>
 *   <li>Any other method or subpath: {@code Admin} only.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class LicenceSurrenderSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL_ROLES = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer licenceSurrenderSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL_ROLES)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);

        return rules -> rules
                .requestMatchers(HttpMethod.POST,
                        PerpetualLicenceSurrenderController.BASE_PATH + "/schedule",
                        PerpetualLicenceSurrenderController.BASE_PATH + "/*/confirm-revocation")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET,
                        PerpetualLicenceSurrenderController.BASE_PATH + "/*")
                .hasAnyAuthority(commercial)
                .requestMatchers(
                        PerpetualLicenceSurrenderController.BASE_PATH,
                        PerpetualLicenceSurrenderController.BASE_PATH + "/**")
                .hasAuthority(admin);
    }
}
