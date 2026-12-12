package com.opencrm.product.sellerread;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductDto;
import com.opencrm.product.catalog.ProductMapper;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import com.opencrm.product.eligibility.EligibilityReasonCode;
import com.opencrm.product.eligibility.EligibilityVerdict;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CandidateEligibilityResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityService;
import com.opencrm.product.sellerread.SellerReadDtos.ConditionalSellerReadResult;
import com.opencrm.product.sellerread.SellerReadDtos.SellerCatalogPageDto;
import com.opencrm.product.sellerread.SellerReadDtos.SellerCatalogQuery;
import com.opencrm.product.sellpermission.ProductSellPermissionRepository;
import com.opencrm.product.sellpermission.SellPermissionService;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-423 (A6.1..A6.2): Filter-before-paginate seller reads, zero-leak facets & scope-bound private ETag reauthorization")
class SellerCatalogConsistencyAndCacheTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final Instant NOW = Instant.parse("2026-12-12T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);

    private ProductRepository productRepo;
    private ProductSellPermissionRepository permissionRepo;
    private ScopedEligibilityService eligibilityService;
    private SellerCatalogReadService service;

    @BeforeEach
    void setUp() {
        productRepo = mock(ProductRepository.class);
        permissionRepo = mock(ProductSellPermissionRepository.class);
        eligibilityService = mock(ScopedEligibilityService.class);
        ProductMapper mapper = mock(ProductMapper.class);
        when(mapper.toDto(any(Product.class))).thenAnswer(inv -> {
            Product p = inv.getArgument(0);
            return ProductDto.builder()
                    .id(p.getId()).sku(p.getSku()).name(p.getName())
                    .category(p.getCategory()).status(p.getStatus()).build();
        });
        SellPermissionService sellPermService = mock(SellPermissionService.class);
        when(sellPermService.isVisibleInProspectSearch(any(), any(), any())).thenReturn(true);
        when(permissionRepo.findByTenantIdAndProductIdInAndDeletedFalse(any(), any())).thenReturn(List.of());

        service = new SellerCatalogReadService(
                productRepo, mapper, permissionRepo, sellPermService, eligibilityService);
        signIn("rep-a", TENANT_A, "CPQ.User");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A6.1: Only raw item #21 (index 20) matches category, status, and eligibility with pageSize=20 -> returned on page 1, totalElements=1, page 2 empty, facets leak ZERO excluded items")
    void a6_1_item21MatchesAfterFilteringReturnsOnPage1WithZeroLeakedFacets() {
        List<Product> rawProducts = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            Product p = Product.builder()
                    .sku(String.format("SKU-%03d", i))
                    .name("Offer " + i)
                    .tenantId(TENANT_A)
                    .productType(ProductType.SAAS_SEAT_NAMED)
                    .category(i <= 10 ? ProductCategory.SERVICES : ProductCategory.SUBSCRIPTION)
                    .status(i == 11 ? ProductStatus.DRAFT : ProductStatus.ACTIVE)
                    .build();
            p.setId((long) i);
            rawProducts.add(p);
        }
        when(productRepo.listByTenant(eq(TENANT_A), isNull(), isNull(), isNull(), eq(Pageable.unpaged())))
                .thenReturn(new PageImpl<>(rawProducts));

        // Only raw item #21 (id=21L) passes account eligibility; items 1..20 and 22..25 are INELIGIBLE
        when(eligibilityService.evaluate(any(EvaluateEligibilityRequest.class))).thenAnswer(inv -> {
            EvaluateEligibilityRequest req = inv.getArgument(0);
            List<CandidateEligibilityResult> results = req.productIds().stream()
                    .map(pid -> new CandidateEligibilityResult(
                            pid,
                            pid == 21L ? EligibilityVerdict.ELIGIBLE : EligibilityVerdict.INELIGIBLE,
                            pid == 21L ? EligibilityReasonCode.ELIGIBLE : EligibilityReasonCode.ACCOUNT_RESTRICTED,
                            "rev-1", NOW, 1L, 1))
                    .toList();
            return new EvaluateEligibilityResponse(TENANT_A, TODAY, NOW, results);
        });

        // Page 1 (0-based page=0), pageSize=20
        SellerCatalogQuery page1Query = new SellerCatalogQuery(
                TENANT_A, "ACC-1", "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.4",
                TODAY, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE, null,
                0, 20, "cat-v1", "assign-hash-1");
        SellerCatalogPageDto page1 = service.searchAuthorized(page1Query);

        assertThat(page1.content()).hasSize(1);
        assertThat(page1.content().getFirst().getId()).isEqualTo(21L);
        assertThat(page1.content().getFirst().getSku()).isEqualTo("SKU-021");
        assertThat(page1.totalElements()).isEqualTo(1L);
        assertThat(page1.totalPages()).isEqualTo(1);
        assertThat(page1.hasNext()).isFalse();
        // Facets reveal ZERO excluded SERVICES or DRAFT or ineligible items
        assertThat(page1.facets().byCategory()).containsOnlyKeys(ProductCategory.SUBSCRIPTION.name());
        assertThat(page1.facets().byCategory().get(ProductCategory.SUBSCRIPTION.name())).isEqualTo(1L);
        assertThat(page1.facets().byStatus()).containsOnlyKeys(ProductStatus.ACTIVE.name());
        assertThat(page1.facets().byStatus().get(ProductStatus.ACTIVE.name())).isEqualTo(1L);

        // Page 2 (0-based page=1) is completely empty
        SellerCatalogQuery page2Query = new SellerCatalogQuery(
                TENANT_A, "ACC-1", "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.4",
                TODAY, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE, null,
                1, 20, "cat-v1", "assign-hash-1");
        SellerCatalogPageDto page2 = service.searchAuthorized(page2Query);
        assertThat(page2.content()).isEmpty();
        assertThat(page2.totalElements()).isEqualTo(1L);
        assertThat(page2.totalPages()).isEqualTo(1);
    }

    @Test
    @DisplayName("A6.2: Conditional If-None-Match returns 304 ONLY for identical authorized scope; account/tenant/channel/assignment/window change recomputes 200 with new ETag or denies 403")
    void a6_2_conditionalEtagReturns304OnlyWhenScopeAndPayloadUnchangedAndReauthorizesFirst() {
        Product p1 = Product.builder()
                .sku("SKU-100").name("Offer 100").tenantId(TENANT_A)
                .productType(ProductType.SAAS_SEAT_NAMED).category(ProductCategory.SUBSCRIPTION)
                .status(ProductStatus.ACTIVE).build();
        p1.setId(100L);
        when(productRepo.listByTenant(eq(TENANT_A), isNull(), isNull(), isNull(), eq(Pageable.unpaged())))
                .thenReturn(new PageImpl<>(List.of(p1)));
        when(eligibilityService.evaluate(any(EvaluateEligibilityRequest.class))).thenReturn(
                new EvaluateEligibilityResponse(TENANT_A, TODAY, NOW, List.of(
                        new CandidateEligibilityResult(100L, EligibilityVerdict.ELIGIBLE,
                                EligibilityReasonCode.ELIGIBLE, "rev-1", NOW, 1L, 1))));

        SellerCatalogQuery baseScope = new SellerCatalogQuery(
                TENANT_A, "ACC-1", "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.4",
                TODAY, null, null, null, 0, 20, "cat-v1", "assign-v1");

        // 1. Initial read -> 200 with private scope-bound ETag
        ConditionalSellerReadResult initial = service.conditionalSearch(baseScope, null);
        assertThat(initial.notModified()).isFalse();
        assertThat(initial.etag()).startsWith("W/\"");
        String etag = initial.etag();

        // 2. Identical scope + matching If-None-Match -> 304 Not Modified
        ConditionalSellerReadResult unchanged = service.conditionalSearch(baseScope, etag);
        assertThat(unchanged.notModified()).isTrue();
        assertThat(unchanged.etag()).isEqualTo(etag);

        // 3. Account changed -> MUST NOT return 304; recomputes 200 with NEW ETag!
        SellerCatalogQuery otherAccount = baseScope.withAccount("ACC-2");
        ConditionalSellerReadResult afterAccountChange = service.conditionalSearch(otherAccount, etag);
        assertThat(afterAccountChange.notModified()).isFalse();
        assertThat(afterAccountChange.etag()).isNotEqualTo(etag);

        // 4. Channel changed -> MUST NOT return 304; recomputes 200 with NEW ETag!
        ConditionalSellerReadResult afterChannelChange = service.conditionalSearch(baseScope.withChannel("PARTNER"), etag);
        assertThat(afterChannelChange.notModified()).isFalse();
        assertThat(afterChannelChange.etag()).isNotEqualTo(etag);

        // 5. Assignment digest changed -> MUST NOT return 304; recomputes 200 with NEW ETag!
        ConditionalSellerReadResult afterAssignChange = service.conditionalSearch(baseScope.withAssignmentDigest("assign-v2"), etag);
        assertThat(afterAssignChange.notModified()).isFalse();
        assertThat(afterAssignChange.etag()).isNotEqualTo(etag);

        // 6. Eligibility window (asOf) changed -> MUST NOT return 304; recomputes 200 with NEW ETag!
        ConditionalSellerReadResult afterWindowChange = service.conditionalSearch(baseScope.withAsOf(TODAY.plusDays(1)), etag);
        assertThat(afterWindowChange.notModified()).isFalse();
        assertThat(afterWindowChange.etag()).isNotEqualTo(etag);

        // 7. Foreign tenant replays Tenant A's ETag -> reauthorizes FIRST and denies 403 FORBIDDEN (NEVER 304!)
        signIn("rep-b", TENANT_B, "CPQ.User");
        assertThatThrownBy(() -> service.conditionalSearch(baseScope, etag))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // 8. Lean single-SKU read resolves owned product in one lookup without extra queries
        signIn("rep-a", TENANT_A, "CPQ.User");
        when(productRepo.findByIdAndDeletedFalse(100L)).thenReturn(Optional.of(p1));
        assertThat(service.getProductLean(100L).getSku()).isEqualTo("SKU-100");
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
