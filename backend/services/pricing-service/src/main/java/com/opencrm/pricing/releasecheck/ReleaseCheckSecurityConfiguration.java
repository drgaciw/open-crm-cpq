package com.opencrm.pricing.releasecheck;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.util.stream.Stream;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ReleaseCheckProperties.class)
class ReleaseCheckSecurityConfiguration {
    @Bean
    OpenCrmSecurityCustomizer releaseCheckSecurityRules() {
        String path = ReleaseCheckController.PATH;
        String admin = EntraRoleAuthorities.authorityFor("Admin");
        String[] readers = Stream.of("Admin", "CFO", "DealDesk", "SalesVP", "CPQ.User")
                .map(EntraRoleAuthorities::authorityFor).toArray(String[]::new);
        return rules -> rules
                .requestMatchers(HttpMethod.POST, path + "/*/review")
                .hasAnyAuthority(admin, EntraRoleAuthorities.authorityFor("CFO"))
                .requestMatchers(HttpMethod.POST, path + "/*/draft", path + "/*/replay").hasAnyAuthority(readers)
                .requestMatchers(HttpMethod.GET, path + "/*").hasAnyAuthority(readers)
                .requestMatchers(path, path + "/**").hasAuthority(admin);
    }
}
