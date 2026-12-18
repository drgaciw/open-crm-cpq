package com.opencrm.product.eligibility;

import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import com.opencrm.product.config.GlobalExceptionHandler;
import com.opencrm.product.security.CatalogWriteRoleRules;
import com.opencrm.product.security.ScopedEligibilityAuthorization;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP MockMvc RBAC &amp; tenant-enforcement tests for DRG-422 using real RS256 {@link TestTokens}
 * through {@link OpenCrmSecurityAutoConfiguration}, {@link ScopedEligibilityAuthorization}, and
 * {@link CatalogWriteRoleRules}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ScopedEligibilityControllerSecurityTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
@DisplayName("DRG-422: ScopedEligibilityController & InternalController RBAC and tenant security")
class ScopedEligibilityControllerSecurityTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final ScopedEligibilityRuleRepository RULE_REPO = mock(ScopedEligibilityRuleRepository.class);
    private static final ProductRepository PRODUCT_REPO = mock(ProductRepository.class);

    private static final String EVALUATE_BODY = """
            {"productIds":[100],"accountId":"ACCT-1","segment":"ENTERPRISE","region":"NA","sellingChannel":"DIRECT","intent":"NEW_BUSINESS","releaseVersion":"2026.2","asOf":"2026-06-15"}
            """;
    private static final String INTERNAL_EVALUATE_BODY = """
            {"productIds":[100],"accountId":"ACCT-1","segment":"ENTERPRISE","region":"NA","sellingChannel":"DIRECT","intent":"NEW_BUSINESS","releaseVersion":"2026.2","asOf":"2026-06-15","tenantId":"11111111-1111-4111-8111-111111111111"}
            """;
    private static final String RE_EVALUATE_BODY = """
            {"priorAssertions":[{"productId":100,"eligibilityRevision":"elig:oldrev"}],"accountId":"ACCT-1","segment":"ENTERPRISE","region":"NA","sellingChannel":"DIRECT","intent":"NEW_BUSINESS","releaseVersion":"2026.2","asOf":"2026-06-15"}
            """;
    private static final String CREATE_RULE_BODY = """
            {"productId":100,"segment":"ENTERPRISE","region":"NA","sellingChannel":"DIRECT","intent":"NEW_BUSINESS","releaseVersion":"2026.2","verdict":"ELIGIBLE","effectiveFrom":"2026-01-01","reasonCode":"ELIGIBLE"}
            """;
    private static final String UPDATE_RULE_BODY = """
            {"verdict":"INELIGIBLE","reasonCode":"REGION_RESTRICTED","active":true}
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            ScopedEligibilityAuthorization.class,
            CatalogWriteRoleRules.class,
            ScopedEligibilityService.class,
            ScopedEligibilityController.class,
            ScopedEligibilityInternalController.class
    })
    static class App {
        @Bean
        ScopedEligibilityRuleRepository scopedEligibilityRuleRepository() {
            return RULE_REPO;
        }

        @Bean
        ProductRepository productRepository() {
            return PRODUCT_REPO;
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(RULE_REPO);
        reset(PRODUCT_REPO);

        Product activeProduct = Product.builder()
                .sku("SKU-100").name("Enterprise Suite")
                .productType(ProductType.SAAS_SEAT_NAMED).category(ProductCategory.SUBSCRIPTION)
                .status(ProductStatus.ACTIVE).tenantId(TENANT_A).build();
        activeProduct.setId(100L);
        activeProduct.setUuid(UUID.randomUUID().toString());

        ScopedEligibilityRule allowRule = ScopedEligibilityRule.builder()
                .tenantId(TENANT_A).productId(100L).segment("ENTERPRISE").region("NA")
                .sellingChannel("DIRECT").intent("NEW_BUSINESS").releaseVersion("2026.2")
                .verdict(EligibilityVerdict.ELIGIBLE).effectiveFrom(LocalDate.of(2026, 1, 1))
                .reasonCode(EligibilityReasonCode.ELIGIBLE).policyVersion(1).active(true).build();
        allowRule.setId(1L);
        allowRule.setUuid("rule-1");

        when(PRODUCT_REPO.findByIdAndDeletedFalse(100L)).thenReturn(Optional.of(activeProduct));
        when(RULE_REPO.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 100L))
                .thenReturn(List.of(allowRule));
        when(RULE_REPO.findByTenantIdAndDeletedFalseOrderByProductIdAscPolicyVersionDescIdDesc(TENANT_A))
                .thenReturn(List.of(allowRule));
        when(RULE_REPO.findByIdAndTenantIdAndDeletedFalse(1L, TENANT_A)).thenReturn(Optional.of(allowRule));
        when(RULE_REPO.save(any(ScopedEligibilityRule.class))).thenAnswer(inv -> {
            ScopedEligibilityRule r = inv.getArgument(0);
            if (r.getId() == null) r.setId(2L);
            if (r.getUuid() == null) r.setUuid("rule-2");
            return r;
        });
    }

    @Test
    void unauthenticatedRequestsAreRejectedWith401() throws Exception {
        mvc.perform(post("/api/v1/products/eligibility/evaluate")
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(RULE_REPO, PRODUCT_REPO);
    }

    @Test
    void cpqUserCanEvaluateReEvaluateAndListRulesButIs403OnRuleWrites() throws Exception {
        String cpqUser = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A).bearer();

        mvc.perform(post("/api/v1/products/eligibility/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].verdict").value("ELIGIBLE"));

        mvc.perform(post("/api/v1/products/eligibility/re-evaluate")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(RE_EVALUATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].assignmentChanged").value(true));

        mvc.perform(get("/api/v1/products/eligibility/rules")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].productId").value(100));

        // Writes are strictly Admin-only
        mvc.perform(post("/api/v1/products/eligibility/rules")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_RULE_BODY))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/v1/products/eligibility/rules/1")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(UPDATE_RULE_BODY))
                .andExpect(status().isForbidden());

        mvc.perform(delete("/api/v1/products/eligibility/rules/1")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanCreateUpdateAndDeleteRules() throws Exception {
        String admin = TestTokens.user("ada", "Admin").tenant(TENANT_A).bearer();

        mvc.perform(post("/api/v1/products/eligibility/rules")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_RULE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.verdict").value("ELIGIBLE"));

        mvc.perform(put("/api/v1/products/eligibility/rules/1")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(UPDATE_RULE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.verdict").value("INELIGIBLE"));

        mvc.perform(delete("/api/v1/products/eligibility/rules/1")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk());
    }

    @Test
    void missingTidClaimFailsClosedWith403TenantRequired() throws Exception {
        String noTid = TestTokens.user("sales", "CPQ.User").tenant("").bearer();

        mvc.perform(post("/api/v1/products/eligibility/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, noTid)
                        .contentType(MediaType.APPLICATION_JSON).content(EVALUATE_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
    }

    @Test
    void internalEndpointsRequireInternalInvokeServiceToken() throws Exception {
        String cpqUser = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A).bearer();
        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();

        mvc.perform(post("/internal/v1/products/eligibility/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(INTERNAL_EVALUATE_BODY))
                .andExpect(status().isForbidden());

        mvc.perform(post("/internal/v1/products/eligibility/evaluate")
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON).content(INTERNAL_EVALUATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].verdict").value("ELIGIBLE"));
    }
}
