package com.opencrm.order.audit;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-468 / ADR-016 fail-closed RBAC rules for {@code GET /api/v1/orders/{orderId}/delivery-audit}
 * mounted onto the single baseline security filter chain via {@link OpenCrmSecurityCustomizer}.
 *
 * <p>Deliberately scopes strictly to {@code /api/v1/orders/*&#47;delivery-audit} so {@code /api/v1/orders}
 * keeps the baseline chain behavior verified by {@code SecurityBaselineTest}.
 */
@Configuration(proxyBeanMethods = false)
public class DeliveryAuditSecurityConfiguration {

    public static final String BASE_PATH = "/api/v1/orders";
    public static final String DELIVERY_AUDIT_PATTERN = BASE_PATH + "/*/delivery-audit";
    private static final String[] AUDIT_READ_ROLES = {"Admin", "DealDesk", "SalesVP", "CFO", "CPQ.User"};

    @Bean
    OpenCrmSecurityCustomizer deliveryAuditSecurityRules() {
        String[] authorities = Stream.of(AUDIT_READ_ROLES)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        return rules -> rules
                .requestMatchers(HttpMethod.GET, DELIVERY_AUDIT_PATTERN)
                .hasAnyAuthority(authorities)
                .requestMatchers(DELIVERY_AUDIT_PATTERN)
                .denyAll();
    }
}
