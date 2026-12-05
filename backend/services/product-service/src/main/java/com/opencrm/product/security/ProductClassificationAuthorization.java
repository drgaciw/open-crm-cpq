package com.opencrm.product.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-493 / BC-15-01: ClassifyProduct is Admin-only until a compliance role exists. GetClassification keeps the
 * baseline authenticated rule. A missing or unknown role is not Admin.
 */
@Configuration
public class ProductClassificationAuthorization {

    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    @Bean
    OpenCrmSecurityCustomizer productClassificationAdminOnly() {
        return rules -> rules.requestMatchers(HttpMethod.PUT, "/api/v1/products/*/classification")
                .hasAuthority(ADMIN);
    }
}
