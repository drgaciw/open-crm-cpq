package com.opencrm.product.relationship;

import com.opencrm.product.config.GlobalExceptionHandler;
import com.opencrm.product.security.ProductRelationshipAuthorization;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP MockMvc RBAC & tenant-enforcement tests for DRG-576 + DRG-599 using real RS256 TestTokens
 * through {@link OpenCrmSecurityAutoConfiguration} + {@link ProductRelationshipAuthorization}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ProductRelationshipAuthorizationTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class ProductRelationshipAuthorizationTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";

    private static final ProductRelationshipRepository REL_REPO = mock(ProductRelationshipRepository.class);
    private static final ProductEligibilityRepository ELIG_REPO = mock(ProductEligibilityRepository.class);
    private static final ProductRelationshipDisputeAuditRepository AUDIT_REPO =
            mock(ProductRelationshipDisputeAuditRepository.class);
    private static final DisputeAuditWriter AUDIT_WRITER = mock(DisputeAuditWriter.class);

    private static final String CREATE_REL_BODY = """
            {"sourceSku":"SKU-A","targetSku":"SKU-B","relationshipType":"UPGRADE","effectiveFrom":"2026-01-01"}
            """;
    private static final String CREATE_ELIG_BODY = """
            {"sku":"SKU-A","lifecycleAction":"RENEW","eligible":true,"effectiveFrom":"2026-01-01"}
            """;
    private static final String DISPUTE_BODY = """
            {"reason":"Target SKU mismatch on enterprise tier"}
            """;
    private static final String RESOLVE_BODY = """
            {"resolutionNote":"Confirmed mapping with product team"}
            """;
    private static final String TRANSITION_BODY = """
            {"sourceSku":"SKU-A","targetSku":"SKU-B","relationshipType":"UPGRADE","lifecycleAction":"UPGRADE","effectiveDate":"2026-06-15","tenantId":"11111111-1111-4111-8111-111111111111"}
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            ProductRelationshipAuthorization.class,
            ProductRelationshipService.class,
            ProductRelationshipController.class,
            ProductRelationshipInternalController.class
    })
    static class App {
        @Bean
        ProductRelationshipRepository productRelationshipRepository() {
            return REL_REPO;
        }

        @Bean
        ProductEligibilityRepository productEligibilityRepository() {
            return ELIG_REPO;
        }

        @Bean
        ProductRelationshipDisputeAuditRepository productRelationshipDisputeAuditRepository() {
            return AUDIT_REPO;
        }

        @Bean
        DisputeAuditWriter disputeAuditWriter() {
            return AUDIT_WRITER;
        }

        @Bean
        CurrentActor currentActor() {
            return new CurrentActor("service:product-service", false);
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;
    private ProductRelationship activeRelationship;
    private ProductRelationship contestedRelationship;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(REL_REPO, ELIG_REPO, AUDIT_REPO, AUDIT_WRITER);

        activeRelationship = ProductRelationship.builder()
                .tenantId(TENANT_A)
                .sourceSku("SKU-A")
                .targetSku("SKU-B")
                .relationshipType(ProductRelationshipType.UPGRADE)
                .relationshipVersion(1)
                .lifecycleStatus(RelationshipLifecycleStatus.ACTIVE)
                .disputeStatus(RelationshipDisputeStatus.ACTIVE)
                .effectiveFrom(LocalDate.of(2026, 1, 1))
                .createdAt(Instant.now())
                .build();
        activeRelationship.setId(1L);
        activeRelationship.setUuid("rel-1");

        contestedRelationship = ProductRelationship.builder()
                .tenantId(TENANT_A)
                .sourceSku("SKU-A")
                .targetSku("SKU-B")
                .relationshipType(ProductRelationshipType.UPGRADE)
                .relationshipVersion(1)
                .lifecycleStatus(RelationshipLifecycleStatus.ACTIVE)
                .disputeStatus(RelationshipDisputeStatus.CONTESTED)
                .effectiveFrom(LocalDate.of(2026, 1, 1))
                .createdAt(Instant.now())
                .build();
        contestedRelationship.setId(2L);
        contestedRelationship.setUuid("rel-2");

        when(REL_REPO.findOwned(1L, TENANT_A)).thenReturn(Optional.of(activeRelationship));
        when(REL_REPO.findOwned(2L, TENANT_A)).thenReturn(Optional.of(contestedRelationship));
        when(REL_REPO.findMaxVersion(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(REL_REPO.save(any(ProductRelationship.class))).thenAnswer(inv -> {
            ProductRelationship r = inv.getArgument(0);
            if (r.getId() == null) {
                r.setId(10L);
            }
            if (r.getUuid() == null) {
                r.setUuid("rel-10");
            }
            return r;
        });
        when(ELIG_REPO.save(any(ProductEligibility.class))).thenAnswer(inv -> {
            ProductEligibility e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(20L);
            }
            if (e.getUuid() == null) {
                e.setUuid("elig-20");
            }
            return e;
        });
        when(REL_REPO.findVersions(TENANT_A, "SKU-A", "SKU-B", ProductRelationshipType.UPGRADE))
                .thenReturn(List.of(activeRelationship));
        when(ELIG_REPO.findEffectiveRules(any(), any(), any(), any())).thenReturn(List.of());
    }

    @Test
    void cpqUserIs403OnAllAdminWriteRoutesIncludingResolve() throws Exception {
        String cpqUser = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A).bearer();

        mvc.perform(post("/api/v1/product-relationships")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_REL_BODY))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/product-relationships/1/activate")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/product-relationships/1/retire")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/product-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_ELIG_BODY))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/product-relationships/2/resolve")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(RESOLVE_BODY))
                .andExpect(status().isForbidden());

        verifyNoInteractions(REL_REPO, ELIG_REPO, AUDIT_REPO, AUDIT_WRITER);
    }

    @ParameterizedTest(name = "commercial role {0} can open dispute on POST /disputes")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"})
    void commercialRolesAreAllowedToOpenDisputes(String role) throws Exception {
        String token = TestTokens.user("caller-" + role, role).tenant(TENANT_A).bearer();

        mvc.perform(post("/api/v1/product-relationships/1/disputes")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(DISPUTE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.disputeStatus").value("CONTESTED"));
    }

    @Test
    void rolelessAndInternalInvokeAre403OnDisputeOpen() throws Exception {
        String roleless = TestTokens.user("nobody").tenant(TENANT_A).bearer();
        String internal = TestTokens.service("cam", "Internal.Invoke").tenant(TENANT_A).bearer();

        mvc.perform(post("/api/v1/product-relationships/1/disputes")
                        .header(HttpHeaders.AUTHORIZATION, roleless)
                        .contentType(MediaType.APPLICATION_JSON).content(DISPUTE_BODY))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/product-relationships/1/disputes")
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON).content(DISPUTE_BODY))
                .andExpect(status().isForbidden());

        verifyNoInteractions(REL_REPO, AUDIT_WRITER);
    }

    @Test
    void adminIsAllowedOnWritesAndResolve() throws Exception {
        String admin = TestTokens.user("ada", "Admin").tenant(TENANT_A).bearer();

        mvc.perform(post("/api/v1/product-relationships")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_REL_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.lifecycleStatus").value("DRAFT"));

        mvc.perform(post("/api/v1/product-eligibility")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_ELIG_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.sku").value("SKU-A"));

        mvc.perform(post("/api/v1/product-relationships/2/resolve")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(RESOLVE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.disputeStatus").value("RESOLVED"));
    }

    @Test
    void missingTidClaimIsRefusedWith403TenantRequired() throws Exception {
        String adminWithoutTid = TestTokens.user("ada", "Admin").tenant("").bearer();
        String cpqWithoutTid = TestTokens.user("sales", "CPQ.User").tenant("").bearer();

        mvc.perform(post("/api/v1/product-relationships")
                        .header(HttpHeaders.AUTHORIZATION, adminWithoutTid)
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_REL_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));

        mvc.perform(get("/api/v1/product-relationships")
                        .header(HttpHeaders.AUTHORIZATION, cpqWithoutTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_REQUIRED"));
    }

    @Test
    void internalAllowedTransitionsRequiresInternalInvoke() throws Exception {
        String cpqUser = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A).bearer();
        String internal = TestTokens.service("cam", "Internal.Invoke").bearer();

        mvc.perform(post("/internal/v1/product-relationships/allowed-transitions")
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON).content(TRANSITION_BODY))
                .andExpect(status().isForbidden());

        mvc.perform(post("/internal/v1/product-relationships/allowed-transitions")
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON).content(TRANSITION_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value(true))
                .andExpect(jsonPath("$.data.applyAllowed").value(true))
                .andExpect(jsonPath("$.data.holdState").value("NONE"));

        mvc.perform(get("/internal/v1/product-relationships/allowed-transitions")
                        .param("sourceSku", "SKU-A")
                        .param("targetSku", "SKU-B")
                        .param("relationshipType", "UPGRADE")
                        .param("lifecycleAction", "UPGRADE")
                        .param("effectiveDate", "2026-06-15")
                        .param("tenantId", TENANT_A)
                        .header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());

        mvc.perform(get("/internal/v1/product-relationships/allowed-transitions")
                        .param("sourceSku", "SKU-A")
                        .param("targetSku", "SKU-B")
                        .param("relationshipType", "UPGRADE")
                        .param("lifecycleAction", "UPGRADE")
                        .param("effectiveDate", "2026-06-15")
                        .param("tenantId", TENANT_A)
                        .header(HttpHeaders.AUTHORIZATION, internal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value(true))
                .andExpect(jsonPath("$.data.applyAllowed").value(true));
    }
}
