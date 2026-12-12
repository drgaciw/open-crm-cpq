package com.opencrm.pricing.ssp;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "opencrm.pricing.ssp.enabled", havingValue = "true")
@EnableConfigurationProperties(SspProperties.class)
class SspSecurityConfiguration {
    @Bean
    OpenCrmSecurityCustomizer sspSecurityRules() {
        return rules -> rules
                .requestMatchers(HttpMethod.POST, SspController.PATH + "/resolve")
                .hasAnyAuthority(EntraRoleAuthorities.authorityFor("CFO"),
                        EntraRoleAuthorities.authorityFor("Admin"),
                        EntraRoleAuthorities.authorityFor("Internal.Invoke"))
                .requestMatchers(SspController.PATH, SspController.PATH + "/**").denyAll();
    }
}
