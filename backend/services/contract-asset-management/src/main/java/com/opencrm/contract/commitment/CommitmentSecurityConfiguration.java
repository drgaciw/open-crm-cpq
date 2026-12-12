package com.opencrm.contract.commitment;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import static com.opencrm.contract.commitment.CommitmentController.PATH;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CommitmentProperties.class)
class CommitmentSecurityConfiguration {
    @Bean
    OpenCrmSecurityCustomizer commitmentRules() {
        String admin = EntraRoleAuthorities.authorityFor("Admin");
        return rules -> rules
                .requestMatchers(HttpMethod.GET, PATH + "/settlements/**")
                .hasAnyAuthority(admin, EntraRoleAuthorities.authorityFor("CFO"))
                .requestMatchers(PATH, PATH + "/**").hasAuthority(admin);
    }
}
