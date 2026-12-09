package com.opencrm.order.saga.observability;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-507 / ADR-016 fail-closed RBAC rules for {@code /api/v1/sagas/**} on the single baseline security filter chain:
 * <ul>
 *   <li>Manual intervention ({@code POST /api/v1/sagas/{id}/resume}, {@code POST /api/v1/sagas/{id}/compensate}) and
 *       the subtree catch-all require {@code Admin} or {@code Ops.Admin}.</li>
 *   <li>Dashboard and detail reads ({@code GET /api/v1/sagas}, {@code GET /api/v1/sagas/{id}}) require {@code Admin},
 *       {@code Ops.Admin}, or {@code DealDesk}.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class SagaObservabilitySecurityConfiguration {

    public static final String BASE_PATH = "/api/v1/sagas";
    private static final String ADMIN = "Admin";
    private static final String OPS_ADMIN = "Ops.Admin";
    private static final String DEAL_DESK = "DealDesk";

    @Bean
    OpenCrmSecurityCustomizer sagaObservabilitySecurityRules() {
        String admin = EntraRoleAuthorities.authorityFor(ADMIN);
        String opsAdmin = EntraRoleAuthorities.authorityFor(OPS_ADMIN);
        String dealDesk = EntraRoleAuthorities.authorityFor(DEAL_DESK);
        return rules -> rules
                .requestMatchers(HttpMethod.POST, BASE_PATH + "/*/resume", BASE_PATH + "/*/compensate")
                .hasAnyAuthority(admin, opsAdmin)
                .requestMatchers(HttpMethod.GET, BASE_PATH, BASE_PATH + "/*")
                .hasAnyAuthority(admin, opsAdmin, dealDesk)
                .requestMatchers(BASE_PATH, BASE_PATH + "/**")
                .hasAnyAuthority(admin, opsAdmin);
    }
}
