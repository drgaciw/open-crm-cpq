package com.opencrm.product.sellerread;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductDto;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.sellerread.SellerReadDtos.ConditionalSellerReadResult;
import com.opencrm.product.sellerread.SellerReadDtos.SellerCatalogPageDto;
import com.opencrm.product.sellerread.SellerReadDtos.SellerCatalogQuery;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * DRG-423 (A6.1..A6.2) read-only seller catalog serving endpoints with filter-before-paginate consistency
 * and private scope-bound {@code ETag} conditional revalidation.
 */
@RestController
@RequestMapping("/api/v1/catalog/seller")
public class SellerCatalogController {

    private final SellerCatalogReadService service;

    public SellerCatalogController(SellerCatalogReadService service) {
        this.service = service;
    }

    @GetMapping("/products")
    public ResponseEntity<ApiResponse<SellerCatalogPageDto>> searchSellerCatalog(
            @RequestParam(required = false) String accountId,
            @RequestParam(required = false) String segment,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String sellingChannel,
            @RequestParam(defaultValue = "NEW_BUSINESS") String intent,
            @RequestParam(required = false) String releaseVersion,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) ProductCategory category,
            @RequestParam(required = false) ProductStatus status,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String catalogVersion,
            @RequestParam(required = false) String assignmentDigest,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        SellerCatalogQuery query = new SellerCatalogQuery(
                ProductTenantResolver.currentTenantId(),
                accountId, segment, region, sellingChannel, intent, releaseVersion,
                asOf, category, status, q, page, size, catalogVersion, assignmentDigest);
        ConditionalSellerReadResult result = service.conditionalSearch(query, ifNoneMatch);
        if (result.notModified()) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .cacheControl(CacheControl.noCache().cachePrivate())
                    .eTag(result.etag())
                    .build();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache().cachePrivate())
                .eTag(result.etag())
                .body(ApiResponse.success(result.page()));
    }

    @GetMapping("/products/{id}")
    public ResponseEntity<ApiResponse<ProductDto>> getProductLean(@PathVariable Long id) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache().cachePrivate())
                .body(ApiResponse.success(service.getProductLean(id)));
    }
}
