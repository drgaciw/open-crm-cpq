package com.opencrm.crm.deal;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

/**
 * DRG-503 fail-closed RBAC rules for {@code /api/v1/deals/analytics/**} mounted onto the single
 * ADR-016 security filter chain via {@link OpenCrmSecurityCustomizer}.
 */
@Configuration(proxyBeanMethods = false)
class WinLossForecastSecurityConfiguration {

    private static final String[] COMMERCIAL = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"};

    @Bean
    OpenCrmSecurityCustomizer winLossForecastRoleRules() {
        String[] commercial = Stream.of(COMMERCIAL)
                .map(EntraRoleAuthorities::authorityFor)
                .toArray(String[]::new);
        return rules -> rules
                .requestMatchers(HttpMethod.GET,
                        WinLossForecastController.BASE_PATH + "/win-loss",
                        WinLossForecastController.BASE_PATH + "/forecast",
                        WinLossForecastController.BASE_PATH + "/readiness")
                .hasAnyAuthority(commercial);
    }
}
