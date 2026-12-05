package com.opencrm.product.security;

import com.opencrm.security.web.EntraRoleAuthorities;
import com.opencrm.security.web.OpenCrmSecurityCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * DRG-419: changing the CategoryTree, assigning attributes to it and placing products are Admin-only. Reads keep
 * the baseline authenticated rule. A missing or unknown role is not Admin.
 */
@Configuration
public class CategoryTreeAuthorization {

    static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    @Bean
    OpenCrmSecurityCustomizer categoryTreeAdminOnly() {
        return rules -> rules
                .requestMatchers(HttpMethod.POST, "/api/v1/catalog/category-tree").hasAuthority(ADMIN)
                .requestMatchers(HttpMethod.PUT,
                        "/api/v1/catalog/category-tree/*/attributes/*",
                        "/api/v1/products/*/category-node")
                .hasAuthority(ADMIN);
    }
}
