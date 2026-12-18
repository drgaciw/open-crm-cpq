package com.opencrm.contract.asset;

import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import com.opencrm.security.web.OpenCrmSecurityProperties;
import com.opencrm.security.web.OpenCrmSecurityProperties.SecurityMode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.UUID;

/** Scope anonymous local asset reads to one server-selected tenant without granting any roles. */
@Configuration(proxyBeanMethods = false)
class DevAssetReadConfiguration implements WebMvcConfigurer {
    static final String TENANT_ATTRIBUTE = DevAssetReadConfiguration.class.getName() + ".tenant";
    private final UUID tenant;

    DevAssetReadConfiguration(OpenCrmSecurityProperties security, Environment environment) {
        tenant = OpenCrmSecurityAutoConfiguration.mode(security, environment) == SecurityMode.DEV
                ? environment.getProperty("opencrm.assets.dev-tenant-id", UUID.class,
                        UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"))
                : null;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (tenant == null) {
            return;
        }
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if ("GET".equals(request.getMethod())
                        && SecurityContextHolder.getContext().getAuthentication() instanceof AnonymousAuthenticationToken) {
                    request.setAttribute(TENANT_ATTRIBUTE, tenant);
                }
                return true;
            }
        }).addPathPatterns("/api/v1/assets", "/api/v1/assets/**");
    }
}
