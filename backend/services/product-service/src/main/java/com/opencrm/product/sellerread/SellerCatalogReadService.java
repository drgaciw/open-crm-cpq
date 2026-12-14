package com.opencrm.product.sellerread;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductDto;
import com.opencrm.product.catalog.ProductMapper;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.eligibility.EligibilityVerdict;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CandidateEligibilityResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityService;
import com.opencrm.product.sellerread.SellerReadDtos.ConditionalSellerReadResult;
import com.opencrm.product.sellerread.SellerReadDtos.SellerCatalogPageDto;
import com.opencrm.product.sellerread.SellerReadDtos.SellerCatalogQuery;
import com.opencrm.product.sellerread.SellerReadDtos.SellerFacetCounts;
import com.opencrm.product.sellpermission.ProductSellPermission;
import com.opencrm.product.sellpermission.ProductSellPermissionRepository;
import com.opencrm.product.sellpermission.SellPermissionService;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * DRG-423 (A6.1..A6.2): Consistent filter-before-paginate seller catalog reads, zero-leak facet counts,
 * lean single-SKU reads, and private scope-bound {@code ETag} revalidation with authorization-first checks.
 */
@Service
public class SellerCatalogReadService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 200;

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final ProductRepository productRepository;
    private final ProductMapper productMapper;
    private final ProductSellPermissionRepository permissionRepository;
    private final SellPermissionService sellPermissionService;
    private final ScopedEligibilityService eligibilityService;

    public SellerCatalogReadService(
            ProductRepository productRepository,
            ProductMapper productMapper,
            ProductSellPermissionRepository permissionRepository,
            SellPermissionService sellPermissionService,
            ScopedEligibilityService eligibilityService) {
        this.productRepository = productRepository;
        this.productMapper = productMapper;
        this.permissionRepository = permissionRepository;
        this.sellPermissionService = sellPermissionService;
        this.eligibilityService = eligibilityService;
    }

    /**
     * A6.1: Applies tenant scope, sell-permission visibility, category/status/text filters, AND DRG-422
     * scoped eligibility strictly BEFORE pagination and facet aggregation.
     */
    @Transactional(readOnly = true)
    public SellerCatalogPageDto searchAuthorized(SellerCatalogQuery query) {
        if (query == null) {
            throw new BusinessException("Seller catalog query is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = authorizeTenantScope(query.tenantId());
        LocalDate asOf = query.asOf() != null ? query.asOf() : LocalDate.now();
        int safePage = Math.max(0, query.page());
        int safeSize = query.size() <= 0 ? DEFAULT_PAGE_SIZE : Math.min(query.size(), MAX_PAGE_SIZE);

        List<Product> tenantProducts = productRepository
                .listByTenant(tenantId, null, null, null, Pageable.unpaged())
                .getContent();

        if (tenantProducts.isEmpty()) {
            return new SellerCatalogPageDto(
                    List.of(), safePage, safeSize, 0L, 0, false,
                    new SellerFacetCounts(Map.of(), Map.of()));
        }

        List<Long> allIds = tenantProducts.stream().map(Product::getId).filter(Objects::nonNull).toList();
        Map<Long, ProductSellPermission> permissionsByProduct = permissionRepository
                .findByTenantIdAndProductIdInAndDeletedFalse(tenantId, allIds)
                .stream()
                .collect(Collectors.toMap(ProductSellPermission::getProductId, Function.identity(), (a, b) -> a));

        List<Product> preEligible = tenantProducts.stream()
                .filter(p -> sellPermissionService.isVisibleInProspectSearch(p, permissionsByProduct.get(p.getId()), asOf))
                .filter(p -> query.category() == null || p.getCategory() == query.category())
                .filter(p -> query.status() == null || p.getStatus() == query.status())
                .filter(p -> matchesText(p, query.textQuery()))
                .toList();

        List<Product> authorized;
        if (preEligible.isEmpty()) {
            authorized = List.of();
        } else {
            List<Long> candidateIds = preEligible.stream().map(Product::getId).toList();
            EvaluateEligibilityResponse eligibility = eligibilityService.evaluate(new EvaluateEligibilityRequest(
                    candidateIds,
                    query.accountId(),
                    query.segment(),
                    query.region(),
                    query.sellingChannel(),
                    query.intent(),
                    query.releaseVersion(),
                    asOf,
                    tenantId));
            Set<Long> eligibleIds = eligibility == null || eligibility.results() == null
                    ? Set.of()
                    : eligibility.results().stream()
                            .filter(r -> r.verdict() == EligibilityVerdict.ELIGIBLE)
                            .map(CandidateEligibilityResult::productId)
                            .collect(Collectors.toSet());

            authorized = preEligible.stream()
                    .filter(p -> eligibleIds.contains(p.getId()))
                    .sorted(Comparator
                            .comparing((Product p) -> p.getSku() == null ? "" : p.getSku())
                            .thenComparing(p -> p.getId() == null ? 0L : p.getId()))
                    .toList();
        }

        long totalElements = authorized.size();
        int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + safeSize - 1) / safeSize);
        int fromIndex = safePage * safeSize;
        List<ProductDto> pageContent = fromIndex >= authorized.size()
                ? List.of()
                : authorized.subList(fromIndex, Math.min(fromIndex + safeSize, authorized.size()))
                        .stream()
                        .map(productMapper::toDto)
                        .toList();
        boolean hasNext = (long) (safePage + 1) * safeSize < totalElements;

        SellerFacetCounts facets = computeZeroLeakFacets(authorized);
        return new SellerCatalogPageDto(pageContent, safePage, safeSize, totalElements, totalPages, hasNext, facets);
    }

    /**
     * A6.2: Reauthorizes caller scope FIRST, recomputes scope-bound private weak {@code ETag}, and returns
     * {@code notModified=true} (HTTP 304) ONLY when authorized and both scope and payload match {@code If-None-Match}.
     */
    @Transactional(readOnly = true)
    public ConditionalSellerReadResult conditionalSearch(SellerCatalogQuery query, String ifNoneMatch) {
        if (query == null) {
            throw new BusinessException("Seller catalog query is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String verifiedTenant = authorizeTenantScope(query.tenantId());
        SellerCatalogPageDto page = searchAuthorized(query);
        String etag = computeScopeBoundEtag(verifiedTenant, query, page);

        if (etagMatches(ifNoneMatch, etag)) {
            return new ConditionalSellerReadResult(true, etag, null);
        }
        return new ConditionalSellerReadResult(false, etag, page);
    }

    /**
     * Lean single-SKU read performing a single tenant-verified lookup without eager graph traversal.
     */
    @Transactional(readOnly = true)
    public ProductDto getProductLean(Long productId) {
        Product product = ProductTenantResolver.requireOwned(productRepository, productId, "Product");
        return productMapper.toDto(product);
    }

    private static String authorizeTenantScope(String requestedTenantId) {
        String callerTenant = ProductTenantResolver.currentTenantId();
        if (callerTenant == null || callerTenant.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (requestedTenantId != null && !requestedTenantId.isBlank()
                && !Objects.equals(callerTenant, requestedTenantId.strip())) {
            throw new BusinessException("Caller is not authorized for the requested tenant scope",
                    HttpStatus.FORBIDDEN, "TENANT_MISMATCH");
        }
        return callerTenant;
    }

    private static boolean matchesText(Product product, String textQuery) {
        if (textQuery == null || textQuery.isBlank()) {
            return true;
        }
        String needle = textQuery.trim().toLowerCase(Locale.ROOT);
        return containsIgnoreCase(product.getSku(), needle)
                || containsIgnoreCase(product.getName(), needle)
                || containsIgnoreCase(product.getDescription(), needle);
    }

    private static boolean containsIgnoreCase(String value, String lowerNeedle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    private static SellerFacetCounts computeZeroLeakFacets(List<Product> authorized) {
        Map<String, Long> byCategory = new LinkedHashMap<>();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (Product p : authorized) {
            if (p.getCategory() != null) {
                byCategory.merge(p.getCategory().name(), 1L, Long::sum);
            }
            if (p.getStatus() != null) {
                byStatus.merge(p.getStatus().name(), 1L, Long::sum);
            }
        }
        return new SellerFacetCounts(Map.copyOf(byCategory), Map.copyOf(byStatus));
    }

    private static String computeScopeBoundEtag(
            String verifiedTenant,
            SellerCatalogQuery query,
            SellerCatalogPageDto page) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("tenantId", verifiedTenant);
        envelope.put("accountId", query.accountId());
        envelope.put("segment", query.segment());
        envelope.put("region", query.region());
        envelope.put("sellingChannel", query.sellingChannel());
        envelope.put("intent", query.intent());
        envelope.put("releaseVersion", query.releaseVersion());
        envelope.put("asOf", query.asOf() == null ? null : query.asOf().toString());
        envelope.put("category", query.category() == null ? null : query.category().name());
        envelope.put("status", query.status() == null ? null : query.status().name());
        envelope.put("textQuery", query.textQuery());
        envelope.put("page", query.page());
        envelope.put("size", query.size());
        envelope.put("catalogVersion", query.catalogVersion());
        envelope.put("assignmentDigest", query.assignmentDigest());
        envelope.put("payload", page);

        String canonical = CANONICAL.writeValueAsString(envelope);
        return "W/\"" + sha256Hex(canonical).substring(0, 32) + "\"";
    }

    private static boolean etagMatches(String ifNoneMatch, String currentEtag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) {
            return false;
        }
        String normalizedCurrent = stripWeakPrefix(currentEtag);
        for (String token : ifNoneMatch.split(",")) {
            String trimmed = token.trim();
            if ("*".equals(trimmed) || trimmed.equals(currentEtag)
                    || stripWeakPrefix(trimmed).equals(normalizedCurrent)) {
                return true;
            }
        }
        return false;
    }

    private static String stripWeakPrefix(String etag) {
        String s = etag.trim();
        return s.startsWith("W/") ? s.substring(2).trim() : s;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
