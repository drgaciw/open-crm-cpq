package com.opencrm.product.sellpermission;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductCreateRequest;
import com.opencrm.product.catalog.ProductDto;
import com.opencrm.product.catalog.ProductMapper;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductService;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import com.opencrm.product.catalog.ProductUpdateRequest;
import com.opencrm.product.eligibility.EligibilityReasonCode;
import com.opencrm.product.eligibility.EligibilityVerdict;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CandidateEligibilityResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityService;
import com.opencrm.product.sellpermission.SellPermissionDtos.AdminSellPermissionPreviewDto;
import com.opencrm.product.sellpermission.SellPermissionDtos.RetireProductCommand;
import com.opencrm.product.sellpermission.SellPermissionDtos.RetirementRecordDto;
import com.opencrm.product.sellpermission.SellPermissionDtos.SellPermissionCheckRequest;
import com.opencrm.product.sellpermission.SellPermissionDtos.SellPermissionDecisionDto;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-418 (A1.1..A1.3): Separate product lifecycle state from dated sell permissions & retirement audit")
class SellPermissionAndRetirementTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-12T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);

    private ProductRepository productRepo;
    private ProductSellPermissionRepository permissionRepo;
    private ProductRetirementRecordRepository retirementRepo;
    private ScopedEligibilityService eligibilityService;
    private ProductService productService;
    private SellPermissionService service;

    @BeforeEach
    void setUp() {
        productRepo = mock(ProductRepository.class);
        permissionRepo = mock(ProductSellPermissionRepository.class);
        retirementRepo = mock(ProductRetirementRecordRepository.class);
        eligibilityService = mock(ScopedEligibilityService.class);
        ProductMapper mapper = mock(ProductMapper.class);
        when(mapper.toDto(any(Product.class))).thenAnswer(inv -> {
            Product p = inv.getArgument(0);
            return ProductDto.builder().id(p.getId()).sku(p.getSku()).name(p.getName()).status(p.getStatus()).build();
        });
        productService = new ProductService(productRepo, mapper, mock(OutboxEventPublisher.class));
        service = new SellPermissionService(
                productRepo, permissionRepo, retirementRepo, eligibilityService, productService,
                Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("admin-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A1.1: Renewal-only V1 is hidden from prospect search, direct NEW_SALES rejected with ERR_SKU_NOT_AVAILABLE_FOR_NEW_BUSINESS, suggests V3 ONLY when V3 passes DRG-422 eligibility")
    void a1_1_renewalOnlyV1HiddenFromProspectSearchAndSuggestsV3OnlyWhenEligible() {
        Product v1 = product(10L, "SKU-V1", ProductStatus.DEPRECATED);
        Product v3 = product(30L, "SKU-V3", ProductStatus.ACTIVE);
        ProductSellPermission v1Perm = ProductSellPermission.builder()
                .tenantId(TENANT_A).productId(10L).successorProductId(30L)
                .newSalesAllowed(false).renewalsAllowed(true).coTermsAllowed(true)
                .expansionAllowed(false).supportAllowed(true).supportCutoffDate(LocalDate.of(2028, 12, 31))
                .requireIncumbentEntitlement(true).build();

        when(productRepo.findByIdAndDeletedFalse(10L)).thenReturn(Optional.of(v1));
        when(productRepo.findByIdAndDeletedFalse(30L)).thenReturn(Optional.of(v3));
        when(permissionRepo.findByTenantIdAndProductIdAndDeletedFalse(TENANT_A, 10L)).thenReturn(Optional.of(v1Perm));
        when(retirementRepo.findByTenantIdAndProductId(TENANT_A, 10L)).thenReturn(Optional.empty());

        // Hidden from prospect search
        assertThat(service.isVisibleInProspectSearch(v1, v1Perm, TODAY)).isFalse();
        assertThat(service.isVisibleInProspectSearch(v3, null, TODAY)).isTrue();

        // Admin preview still shows successor & dated windows
        AdminSellPermissionPreviewDto preview = service.adminPreview(10L);
        assertThat(preview.successorProductId()).isEqualTo(30L);
        assertThat(preview.successorSku()).isEqualTo("SKU-V3");
        assertThat(preview.supportCutoffDate()).isEqualTo(LocalDate.of(2028, 12, 31));

        // 1. V3 passes DRG-422 eligibility -> reject V1 with ERR_SKU_NOT_AVAILABLE_FOR_NEW_BUSINESS AND suggest V3
        when(eligibilityService.evaluate(any(EvaluateEligibilityRequest.class))).thenReturn(
                new EvaluateEligibilityResponse(TENANT_A, TODAY, NOW, List.of(
                        new CandidateEligibilityResult(30L, EligibilityVerdict.ELIGIBLE,
                                EligibilityReasonCode.ELIGIBLE, "rev-1", NOW, 1L, 1))));

        SellPermissionDecisionDto withEligibleV3 = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.NEW_SALES, "PROSPECT-1", false, null,
                "ENTERPRISE", "NA", "DIRECT", "2026.4", TODAY, null));
        assertThat(withEligibleV3.permitted()).isFalse();
        assertThat(withEligibleV3.errorCode()).isEqualTo(SellPermissionService.ERR_SKU_NOT_AVAILABLE_FOR_NEW_BUSINESS);
        assertThat(withEligibleV3.suggestedSuccessorProductId()).isEqualTo(30L);
        assertThat(withEligibleV3.suggestedSuccessorSku()).isEqualTo("SKU-V3");

        // 2. V3 fails DRG-422 eligibility for this prospect -> reject V1 and do NOT suggest V3!
        when(eligibilityService.evaluate(any(EvaluateEligibilityRequest.class))).thenReturn(
                new EvaluateEligibilityResponse(TENANT_A, TODAY, NOW, List.of(
                        new CandidateEligibilityResult(30L, EligibilityVerdict.INELIGIBLE,
                                EligibilityReasonCode.REGION_RESTRICTED, "rev-2", NOW, 2L, 1))));

        SellPermissionDecisionDto withIneligibleV3 = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.NEW_SALES, "PROSPECT-EMEA", false, null,
                "ENTERPRISE", "EMEA", "DIRECT", "2026.4", TODAY, null));
        assertThat(withIneligibleV3.permitted()).isFalse();
        assertThat(withIneligibleV3.errorCode()).isEqualTo(SellPermissionService.ERR_SKU_NOT_AVAILABLE_FOR_NEW_BUSINESS);
        assertThat(withIneligibleV3.suggestedSuccessorProductId()).isNull();
        assertThat(withIneligibleV3.suggestedSuccessorSku()).isNull();
    }

    @Test
    @DisplayName("A1.2: Incumbent permitted RENEWAL & CO_TERM within entitlement; EXPANSION & non-incumbent rejected; ending sales preserves SUPPORT through cutoff")
    void a1_2_incumbentRenewalCoTermPermittedWhileExpansionAndNonIncumbentRejectedAndSupportPreserved() {
        Product v1 = product(10L, "SKU-V1", ProductStatus.DEPRECATED);
        ProductSellPermission v1Perm = ProductSellPermission.builder()
                .tenantId(TENANT_A).productId(10L)
                .newSalesAllowed(true).newSalesCutoffDate(LocalDate.of(2026, 6, 30)) // sales ended!
                .renewalsAllowed(true).renewalsCutoffDate(LocalDate.of(2027, 12, 31))
                .coTermsAllowed(true).coTermsCutoffDate(LocalDate.of(2027, 12, 31))
                .expansionAllowed(false)
                .supportAllowed(true).supportCutoffDate(LocalDate.of(2028, 12, 31))
                .requireIncumbentEntitlement(true).build();

        when(productRepo.findByIdAndDeletedFalse(10L)).thenReturn(Optional.of(v1));
        when(permissionRepo.findByTenantIdAndProductIdAndDeletedFalse(TENANT_A, 10L)).thenReturn(Optional.of(v1Perm));

        // Incumbent RENEWAL within entitlement -> PERMITTED
        SellPermissionDecisionDto renewalOk = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.RENEWAL, "ACC-INCUMBENT", true, LocalDate.of(2027, 6, 30),
                "ENTERPRISE", "NA", "DIRECT", "2026.4", TODAY, null));
        assertThat(renewalOk.permitted()).isTrue();

        // Incumbent CO_TERM within entitlement -> PERMITTED
        SellPermissionDecisionDto coTermOk = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.CO_TERM, "ACC-INCUMBENT", true, LocalDate.of(2027, 6, 30),
                "ENTERPRISE", "NA", "DIRECT", "2026.4", TODAY, null));
        assertThat(coTermOk.permitted()).isTrue();

        // Incumbent EXPANSION -> REJECTED
        SellPermissionDecisionDto expansionDenied = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.EXPANSION, "ACC-INCUMBENT", true, LocalDate.of(2027, 6, 30),
                "ENTERPRISE", "NA", "DIRECT", "2026.4", TODAY, null));
        assertThat(expansionDenied.permitted()).isFalse();
        assertThat(expansionDenied.errorCode()).isEqualTo(SellPermissionService.ERR_SKU_ACTION_NOT_PERMITTED);

        // Non-incumbent RENEWAL -> REJECTED
        SellPermissionDecisionDto nonIncumbentDenied = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.RENEWAL, "ACC-OTHER", false, null,
                "ENTERPRISE", "NA", "DIRECT", "2026.4", TODAY, null));
        assertThat(nonIncumbentDenied.permitted()).isFalse();
        assertThat(nonIncumbentDenied.errorCode()).isEqualTo(SellPermissionService.ERR_INCUMBENT_ENTITLEMENT_REQUIRED);

        // Ending newSales cutoff preserves SUPPORT through its own cutoff date (2028-12-31)
        SellPermissionDecisionDto supportOk = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.SUPPORT, "ACC-INCUMBENT", true, LocalDate.of(2027, 6, 30),
                "ENTERPRISE", "NA", "DIRECT", "2026.4", LocalDate.of(2028, 12, 31), null));
        assertThat(supportOk.permitted()).isTrue();
        assertThat(supportOk.supportPermittedThrough()).isEqualTo(LocalDate.of(2028, 12, 31));

        SellPermissionDecisionDto supportAfterCutoff = service.evaluateAction(new SellPermissionCheckRequest(
                10L, CommercialAction.SUPPORT, "ACC-INCUMBENT", true, LocalDate.of(2027, 6, 30),
                "ENTERPRISE", "NA", "DIRECT", "2026.4", LocalDate.of(2029, 1, 1), null));
        assertThat(supportAfterCutoff.permitted()).isFalse();
    }

    @Test
    @DisplayName("A1.3: Reject generic-update retire bypass; dedicated retire persists one record with actor/effectiveDate/reason; block reactivation & same-tenant SKU reuse while staying readable")
    void a1_3_retireBypassRejectedDedicatedRetirePersistsRecordAndBlocksReactivationAndSkuReuse() {
        Product active = product(20L, "SKU-EOL-20", ProductStatus.ACTIVE);
        when(productRepo.findByIdAndDeletedFalse(20L)).thenReturn(Optional.of(active));
        when(productRepo.findByTenantIdAndSkuAndDeletedFalse(TENANT_A, "SKU-EOL-20")).thenReturn(Optional.of(active));
        when(productRepo.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(retirementRepo.findByTenantIdAndProductId(TENANT_A, 20L)).thenReturn(Optional.empty());
        when(retirementRepo.save(any(ProductRetirementRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        // 1. Generic update trying to set status=RETIRED is rejected
        ProductUpdateRequest bypass = new ProductUpdateRequest();
        bypass.setStatus(ProductStatus.RETIRED);
        assertThatThrownBy(() -> productService.update(20L, bypass))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("INVALID_STATUS_TRANSITION"));
        assertThat(active.getStatus()).isEqualTo(ProductStatus.ACTIVE);

        // 2. Dedicated retire command persists ONE retirement record with actor, effectiveDate, reason
        RetirementRecordDto record = service.retireProduct(20L, new RetireProductCommand(
                "user:admin-1", LocalDate.of(2026, 12, 31), "Replaced by V3"));
        assertThat(active.getStatus()).isEqualTo(ProductStatus.RETIRED);
        assertThat(record.actorId()).isEqualTo("user:admin-1");
        assertThat(record.effectiveDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(record.reason()).isEqualTo("Replaced by V3");
        verify(retirementRepo, times(1)).save(any(ProductRetirementRecord.class));

        // 3. Historical SKU stays resolvable for read/audit
        assertThat(productService.getBySku("SKU-EOL-20").getStatus()).isEqualTo(ProductStatus.RETIRED);

        // 4. Reactivation is forbidden
        assertThatThrownBy(() -> productService.activate(20L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RETIRED");

        // 5. Same-tenant SKU reuse is forbidden
        when(productRepo.existsByTenantIdAndSkuAndDeletedFalse(TENANT_A, "SKU-EOL-20")).thenReturn(true);
        ProductCreateRequest reuse = ProductCreateRequest.builder()
                .sku("SKU-EOL-20").name("Reused").productType(ProductType.SAAS_SEAT_NAMED)
                .category(ProductCategory.SUBSCRIPTION).build();
        assertThatThrownBy(() -> productService.create(reuse))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("DUPLICATE_SKU"));
    }

    private static Product product(Long id, String sku, ProductStatus status) {
        Product p = Product.builder()
                .sku(sku).name(sku).tenantId(TENANT_A)
                .productType(ProductType.SAAS_SEAT_NAMED)
                .category(ProductCategory.SUBSCRIPTION)
                .status(status).build();
        p.setId(id);
        return p;
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
