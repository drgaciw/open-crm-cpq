package com.opencrm.order.licence;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-495 / ADR-016 fail-closed RBAC rules for export licence determination endpoints mounted onto the
 * single baseline security filter chain via {@link OpenCrmSecurityCustomizer}.
 *
 * <p>Scoped strictly to {@code /api/v1/orders/*&#47;licence/**} so {@code /api/v1/orders} preserves baseline
 * behavior verified by {@code SecurityBaselineTest} and {@code OrderServiceScaffoldIntegrationTest}.
 */
@Configuration(proxyBeanMethods = false)
public class LicenceDeterminationSecurityConfiguration {

    public static final String BASE_PATH = "/api/v1/orders";
    public static final String LICENCE_READ_PATTERN = BASE_PATH + "/*/licence";
    public static final String LICENCE_DETERMINE_PATTERN = BASE_PATH + "/*/licence/determine";
    public static final String LICENCE_CLEAR_PATTERN = BASE_PATH + "/*/licence/clear";
    public static final String LICENCE_ANY_SUBPATH = BASE_PATH + "/*/licence/**";

    private static final String[] READ_AND_DETERMINE_ROLES = {"Admin", "DealDesk", "SalesVP", "CFO", "CPQ.User"};
    private static final String[] CLEARANCE_ROLES = {"Admin", "DealDesk", "SalesVP", "CFO"};

    @Bean
    OpenCrmSecurityCustomizer licenceDeterminationSecurityRules() {
        String[] readAndDetermine = authorities(READ_AND_DETERMINE_ROLES);
        String[] clearance = authorities(CLEARANCE_ROLES);
        return rules -> rules
                .requestMatchers(HttpMethod.GET, LICENCE_READ_PATTERN)
                .hasAnyAuthority(readAndDetermine)
                .requestMatchers(HttpMethod.POST, LICENCE_DETERMINE_PATTERN)
                .hasAnyAuthority(readAndDetermine)
                .requestMatchers(HttpMethod.POST, LICENCE_CLEAR_PATTERN)
                .hasAnyAuthority(clearance)
                .requestMatchers(LICENCE_READ_PATTERN, LICENCE_ANY_SUBPATH)
                .denyAll();
    }

    private static String[] authorities(String[] roles) {
        return Stream.of(roles)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
    }
}
