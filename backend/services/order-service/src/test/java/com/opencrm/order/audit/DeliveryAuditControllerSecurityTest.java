package com.opencrm.order.audit;

import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(
        classes = DeliveryAuditControllerSecurityTest.TestApp.class,
        initializers = ConfigDataApplicationContextInitializer.class
)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.saga.enabled=true"
})
@DisplayName("DRG-468 DeliveryAuditController ADR-016 RBAC & tenant security tests")
class DeliveryAuditControllerSecurityTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";

    @Configuration
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            DeliveryAuditSecurityConfiguration.class,
            DeliveryAuditController.class
    })
    static class TestApp {
        @Bean
        DeliveryAuditService deliveryAuditService() {
            return Mockito.mock(DeliveryAuditService.class);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private DeliveryAuditService deliveryAuditService;

    private MockMvc mvc;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        reset(deliveryAuditService);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        orderId = UUID.randomUUID();
    }

    @Test
    @DisplayName("anonymous receives 401; wrong role or service token receives 403; POST is denied 403")
    void enforcesAuthenticationAndRoleAllowlist() throws Exception {
        mvc.perform(get("/api/v1/orders/{id}/delivery-audit", orderId))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/orders/{id}/delivery-audit", orderId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("bob").tenant(TENANT_A).bearer()))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/orders/{id}/delivery-audit", orderId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("svc", "Internal.Invoke").bearer()))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/orders/{id}/delivery-audit", orderId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("authorized role without tid receives 403; with tid receives 200 and 404 on missing/foreign order")
    void enforcesVerifiedTenantClaimAndAuthorizedRead() throws Exception {
        mvc.perform(get("/api/v1/orders/{id}/delivery-audit", orderId)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenant("").bearer()))
                .andExpect(status().isForbidden());

        DeliveryAuditEntry entry = new DeliveryAuditEntry(
                UUID.randomUUID(), TENANT_A, orderId, null, DeliveryMilestone.ORDER_FULFILLED,
                "user:oid-1", "a".repeat(64), "fulfilled", Instant.parse("2026-12-11T12:00:00Z"));
        when(deliveryAuditService.listOrderAudit(TENANT_A, orderId)).thenReturn(List.of(entry));

        for (String role : List.of("Admin", "DealDesk", "SalesVP", "CFO", "CPQ.User")) {
            mvc.perform(get("/api/v1/orders/{id}/delivery-audit", orderId)
                            .header(HttpHeaders.AUTHORIZATION, TestTokens.user("user-" + role, role).tenant(TENANT_A).bearer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].milestone").value("ORDER_FULFILLED"))
                    .andExpect(jsonPath("$.data[0].evidenceHash").value("a".repeat(64)));
        }

        UUID foreignOrder = UUID.randomUUID();
        when(deliveryAuditService.listOrderAudit(TENANT_A, foreignOrder)).thenThrow(new OrderNotFoundException(foreignOrder));
        mvc.perform(get("/api/v1/orders/{id}/delivery-audit", foreignOrder)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ORDER_NOT_FOUND"));
    }
}
