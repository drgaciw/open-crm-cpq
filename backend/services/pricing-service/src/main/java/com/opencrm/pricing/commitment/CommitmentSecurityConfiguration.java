package com.opencrm.pricing.commitment;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import static com.opencrm.pricing.commitment.CommitmentController.PATH;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CommitmentProperties.class)
class CommitmentSecurityConfiguration {
    @Bean
    OpenCrmSecurityCustomizer commitmentRules() {
        String admin = EntraRoleAuthorities.authorityFor("Admin");
        return rules -> rules
                .requestMatchers(HttpMethod.POST, PATH + "/preview")
                .hasAnyAuthority(admin, EntraRoleAuthorities.authorityFor("CPQ.User"),
                        EntraRoleAuthorities.authorityFor("DealDesk"), EntraRoleAuthorities.authorityFor("SalesVP"),
                        EntraRoleAuthorities.authorityFor("CFO"))
                .requestMatchers(PATH, PATH + "/**").hasAuthority(admin);
    }
}
