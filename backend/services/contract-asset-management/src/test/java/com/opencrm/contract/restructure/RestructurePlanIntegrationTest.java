package com.opencrm.contract.restructure;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-559 PostgreSQL 16 integration test verifying same-tenant vs cross-tenant {@code priorAgreementId}
 * enforcement against the real {@code contracts} table plus deterministic 3-unit create-before-terminate
 * plan output and DRG-341 hybrid-pair refusal.
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"
})
@DisplayName("DRG-559 PostgreSQL 16 RestructurePlan same-tenant vs cross-tenant IT")
class RestructurePlanIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

    @Autowired WebApplicationContext context;
    @Autowired ContractHeaderRepository contracts;
    @Autowired PlatformTransactionManager transactions;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    @DisplayName("same-tenant priorAgreementId returns 3-unit plan with s4ExecutionHeld=true; cross-tenant returns 403 CROSS_TENANT_PRIOR_AGREEMENT")
    void sameTenantAndCrossTenantPriorAgreement() throws Exception {
        ContractHeader contractA = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(TENANT_A)
                        .contractNumber("C-559-A-" + UUID.randomUUID().toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2025, 1, 1))
                        .endDate(LocalDate.of(2027, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("it-seed")
                        .build()));

        String body = """
                {
                  "intent": "RESTRUCTURE",
                  "priorAgreementId": "%s",
                  "effectiveDate": "2026-07-01",
                  "creditPolicyRef": "DRG-573:credit-stack:v1",
                  "hybridMigrationPair": false,
                  "lines": [
                    {
                      "role": "MAINTENANCE",
                      "action": "TERMINATE",
                      "sourceLineRef": "LINE-MAINT-1",
                      "productFamily": "ONPREM_SUPPORT"
                    },
                    {
                      "role": "PERPETUAL_SURRENDER",
                      "action": "TERMINATE",
                      "sourceLineRef": "LINE-PERP-1",
                      "entitlementEndDate": "2026-09-30",
                      "productFamily": "ONPREM_PERPETUAL"
                    },
                    {
                      "role": "SAAS_TARGET",
                      "action": "ADD",
                      "targetProductExternalId": "SKU-SAAS-CU",
                      "quantitySemantics": "ABSOLUTE",
                      "quantity": 160,
                      "productFamily": "SAAS"
                    }
                  ]
                }
                """.formatted(contractA.getId());

        String repA = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String repB = TestTokens.user("rep-b", "CPQ.User").tenant(TENANT_B.toString()).bearer();

        // 1. Same-tenant succeeds with exact 3-unit create-before-terminate plan & s4ExecutionHeld=true
        mvc.perform(post(RestructurePlanController.PATH + "/plan")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("RESTRUCTURE"))
                .andExpect(jsonPath("$.data.priorAgreementId").value(contractA.getId().toString()))
                .andExpect(jsonPath("$.data.creditPolicyRef").value("DRG-573:credit-stack:v1"))
                .andExpect(jsonPath("$.data.persisted").value(false))
                .andExpect(jsonPath("$.data.s4ExecutionHeld").value(true))
                .andExpect(jsonPath("$.data.units[0].dependencyOrder").value(1))
                .andExpect(jsonPath("$.data.units[0].unitKind").value("CREATE_SAAS_SUBSCRIPTION"))
                .andExpect(jsonPath("$.data.units[1].dependencyOrder").value(2))
                .andExpect(jsonPath("$.data.units[1].unitKind").value("END_MAINTENANCE"))
                .andExpect(jsonPath("$.data.units[2].dependencyOrder").value(3))
                .andExpect(jsonPath("$.data.units[2].unitKind").value("REVOKE_PERPETUAL_ENTITLEMENT"))
                .andExpect(jsonPath("$.data.units[2].notBefore").value("2026-09-30"));

        // 2. Cross-tenant caller receives 403 CROSS_TENANT_PRIOR_AGREEMENT
        mvc.perform(post(RestructurePlanController.PATH + "/plan")
                        .header(HttpHeaders.AUTHORIZATION, repB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(RestructurePlanService.CROSS_TENANT_PRIOR_AGREEMENT));

        // 3. Hybrid migration pair flag refused 422 HYBRID_PAIR_NOT_RESTRUCTURE
        String hybridBody = body.replace("\"hybridMigrationPair\": false", "\"hybridMigrationPair\": true");
        mvc.perform(post(RestructurePlanController.PATH + "/plan")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hybridBody))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(RestructurePlanService.HYBRID_PAIR_NOT_RESTRUCTURE));
    }
}
