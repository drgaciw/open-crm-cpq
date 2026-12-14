package com.opencrm.product.sellerread;

import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductDto;
import com.opencrm.product.catalog.ProductStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * DTOs for DRG-423 (A6.1..A6.2) filter-before-paginate seller catalog reads and scope-bound private ETag revalidation.
 */
public final class SellerReadDtos {

    private SellerReadDtos() {
    }

    public record SellerCatalogQuery(
            String tenantId,
            String accountId,
            String segment,
            String region,
            String sellingChannel,
            String intent,
            String releaseVersion,
            LocalDate asOf,
            ProductCategory category,
            ProductStatus status,
            String textQuery,
            int page,
            int size,
            String catalogVersion,
            String assignmentDigest) {

        public SellerCatalogQuery withAccount(String nextAccountId) {
            return new SellerCatalogQuery(
                    tenantId, nextAccountId, segment, region, sellingChannel, intent, releaseVersion,
                    asOf, category, status, textQuery, page, size, catalogVersion, assignmentDigest);
        }

        public SellerCatalogQuery withChannel(String nextChannel) {
            return new SellerCatalogQuery(
                    tenantId, accountId, segment, region, nextChannel, intent, releaseVersion,
                    asOf, category, status, textQuery, page, size, catalogVersion, assignmentDigest);
        }

        public SellerCatalogQuery withAssignmentDigest(String nextDigest) {
            return new SellerCatalogQuery(
                    tenantId, accountId, segment, region, sellingChannel, intent, releaseVersion,
                    asOf, category, status, textQuery, page, size, catalogVersion, nextDigest);
        }

        public SellerCatalogQuery withAsOf(LocalDate nextAsOf) {
            return new SellerCatalogQuery(
                    tenantId, accountId, segment, region, sellingChannel, intent, releaseVersion,
                    nextAsOf, category, status, textQuery, page, size, catalogVersion, assignmentDigest);
        }
    }

    public record SellerFacetCounts(
            Map<String, Long> byCategory,
            Map<String, Long> byStatus) {
    }

    public record SellerCatalogPageDto(
            List<ProductDto> content,
            int page,
            int size,
            long totalElements,
            int totalPages,
            boolean hasNext,
            SellerFacetCounts facets) {
    }

    public record ConditionalSellerReadResult(
            boolean notModified,
            String etag,
            SellerCatalogPageDto page) {
    }
}
