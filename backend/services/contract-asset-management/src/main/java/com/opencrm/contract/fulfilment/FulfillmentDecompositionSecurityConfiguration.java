package com.opencrm.contract.fulfilment;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-578 role authorization for {@code /api/v1/contracts/fulfilment-decomposition/**}.
 */
@Configuration(proxyBeanMethods = false)
class FulfillmentDecompositionSecurityConfiguration {

    private static final String ADMIN = "Admin";
    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", ADMIN};

    @Bean
    OpenCrmSecurityCustomizer fulfilmentDecompositionSecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        return rules -> rules
                .requestMatchers(HttpMethod.POST, FulfillmentDecompositionController.PATH + "/decompose")
                .hasAnyAuthority(commercial)
                .requestMatchers(HttpMethod.GET, FulfillmentDecompositionController.PATH + "/documents/*")
                .hasAnyAuthority(commercial)
                .requestMatchers(FulfillmentDecompositionController.PATH, FulfillmentDecompositionController.PATH + "/**")
                .hasAuthority(admin);
    }
}
