package com.opencrm.product.catalog;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.bundle.BundleStructureController;
import com.opencrm.product.bundle.BundleStructureService;
import com.opencrm.product.bundle.ResolvedBundleDto;
import com.opencrm.product.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-423 / BC-01-06 catalog serving API: DTO-only read responses, ETag / X-Catalog-Version caching headers,
 * tenant-scoped misses (404 without cache headers) and a GetProduct latency budget.
 */
@DisplayName("Catalog serving API (DRG-423)")
class CatalogServingApiHttpTest {

    private static final String VERSION = "11111111-1111-1111-1111-111111111111";

    private CatalogPublishService catalog;
    private BundleStructureService bundles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        catalog = mock(CatalogPublishService.class);
        bundles = mock(BundleStructureService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CatalogController(catalog), new BundleStructureController(bundles))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter()).build();
    }

    private static PublishedProductDto product(long id) {
        return PublishedProductDto.builder().catalogVersionId(VERSION).productId(id).productUuid("uuid-" + id)
                .sku("SKU-" + id).name("Widget " + id).productType(ProductType.CUSTOM)
                .category(ProductCategory.SUBSCRIPTION).status(ProductStatus.ACTIVE)
                .listPrice(new BigDecimal("42.00")).currency("USD").build();
    }

    private static CatalogVersionDto version() {
        return CatalogVersionDto.builder().versionId(VERSION).versionNumber(3).productCount(1).build();
    }

    @Test
    @DisplayName("GetProduct returns the DTO with ETag, X-Catalog-Version and private revalidation")
    void getProductCarriesCachingHeaders() throws Exception {
        when(catalog.getPublishedProduct(VERSION, 7L)).thenReturn(product(7L));

        mvc.perform(get("/api/v1/catalog/versions/{v}/products/{p}", VERSION, 7L))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + VERSION + ":product-7\""))
                .andExpect(header().string("X-Catalog-Version", VERSION))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache, private"))
                .andExpect(jsonPath("$.data.sku").value("SKU-7"))
                // DTO, not the persistence model: no tenant or audit columns leak.
                .andExpect(jsonPath("$.data.tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.deleted").doesNotExist());
    }

    @Test
    @DisplayName("If-None-Match with the current ETag yields 304 for GetProduct")
    void getProductConditionalRequestReturnsNotModified() throws Exception {
        when(catalog.getPublishedProduct(VERSION, 7L)).thenReturn(product(7L));

        mvc.perform(get("/api/v1/catalog/versions/{v}/products/{p}", VERSION, 7L)
                        .header(HttpHeaders.IF_NONE_MATCH, "W/\"" + VERSION + ":product-7\""))
                .andExpect(status().isNotModified())
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + VERSION + ":product-7\""));
    }

    @Test
    @DisplayName("A stale If-None-Match gets a full 200 with the new ETag")
    void staleEtagGetsFullResponse() throws Exception {
        when(catalog.getPublishedProduct(VERSION, 7L)).thenReturn(product(7L));

        mvc.perform(get("/api/v1/catalog/versions/{v}/products/{p}", VERSION, 7L)
                        .header(HttpHeaders.IF_NONE_MATCH, "W/\"other-version:product-7\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value("SKU-7"));
    }

    @Test
    @DisplayName("ListSellableProducts (latest) is stamped with the pinned version it was read from")
    void listSellableProductsCarriesVersion() throws Exception {
        when(catalog.getLatest()).thenReturn(version());
        when(catalog.listPublishedProducts(VERSION)).thenReturn(List.of(product(1L), product(2L)));

        mvc.perform(get("/api/v1/catalog/versions/latest/products"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + VERSION + ":products\""))
                .andExpect(header().string("X-Catalog-Version", VERSION))
                .andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(get("/api/v1/catalog/versions/latest/products")
                        .header(HttpHeaders.IF_NONE_MATCH, "W/\"" + VERSION + ":products\""))
                .andExpect(status().isNotModified());
    }

    @Test
    @DisplayName("Version metadata endpoints carry the version ETag")
    void versionEndpointsCarryEtag() throws Exception {
        when(catalog.getLatest()).thenReturn(version());
        when(catalog.getByVersionId(VERSION)).thenReturn(version());

        mvc.perform(get("/api/v1/catalog/versions/latest"))
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + VERSION + "\""));
        mvc.perform(get("/api/v1/catalog/versions/{v}", VERSION))
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + VERSION + "\""))
                .andExpect(header().string("X-Catalog-Version", VERSION));
    }

    @Test
    @DisplayName("Cross-tenant: a version or product the caller's tenant does not own is 404 with no ETag")
    void crossTenantReadsAre404WithoutCacheHeaders() throws Exception {
        when(catalog.getPublishedProduct("foreign", 7L)).thenThrow(new ResourceNotFoundException("CatalogVersion", "foreign"));
        when(catalog.listPublishedProducts("foreign")).thenThrow(new ResourceNotFoundException("CatalogVersion", "foreign"));
        when(catalog.getByVersionId("foreign")).thenThrow(new ResourceNotFoundException("CatalogVersion", "foreign"));
        when(catalog.getLatest()).thenThrow(new ResourceNotFoundException("CatalogVersion for tenant: other"));

        // Even a matching If-None-Match must not turn a miss into a 304.
        for (String path : List.of("/api/v1/catalog/versions/foreign/products/7", "/api/v1/catalog/versions/foreign/products",
                "/api/v1/catalog/versions/foreign", "/api/v1/catalog/versions/latest",
                "/api/v1/catalog/versions/latest/products")) {
            mvc.perform(get(path).header(HttpHeaders.IF_NONE_MATCH, "*"))
                    .andExpect(status().isNotFound())
                    .andExpect(header().doesNotExist(HttpHeaders.ETAG))
                    .andExpect(header().doesNotExist("X-Catalog-Version"));
        }
    }

    @Test
    @DisplayName("ResolveBundle: content-derived ETag is stable, changes with the structure, and honours 304")
    void resolveBundleEtag() throws Exception {
        when(bundles.resolve(5L)).thenReturn(bundle("Bundle A"));
        String etag = mvc.perform(get("/api/v1/product-bundles/5/resolve"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache, private"))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).startsWith("W/\"");

        mvc.perform(get("/api/v1/product-bundles/5/resolve").header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified());

        when(bundles.resolve(5L)).thenReturn(bundle("Bundle B"));
        mvc.perform(get("/api/v1/product-bundles/5/resolve").header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Bundle B"));
    }

    @Test
    @DisplayName("Cross-tenant: ResolveBundle on another tenant's bundle is 404 with no ETag")
    void resolveBundleCrossTenantIs404() throws Exception {
        when(bundles.resolve(99L)).thenThrow(new ResourceNotFoundException("ProductBundle", 99L));

        mvc.perform(get("/api/v1/product-bundles/99/resolve").header(HttpHeaders.IF_NONE_MATCH, "*"))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist(HttpHeaders.ETAG));
    }

    /**
     * Latency budget for the GetProduct HTTP path (routing, headers, JSON). The service is a stub, so this bounds the
     * serving layer only; it does not measure the database read or the network.
     */
    @Test
    @DisplayName("GetProduct serving-layer p95 stays under 100 ms")
    void getProductServingLayerP95UnderBudget() throws Exception {
        when(catalog.getPublishedProduct(VERSION, 7L)).thenReturn(product(7L));
        for (int i = 0; i < 100; i++) {
            mvc.perform(get("/api/v1/catalog/versions/{v}/products/{p}", VERSION, 7L)).andReturn();
        }
        List<Long> nanos = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            long start = System.nanoTime();
            mvc.perform(get("/api/v1/catalog/versions/{v}/products/{p}", VERSION, 7L)).andExpect(status().isOk());
            nanos.add(System.nanoTime() - start);
        }
        Collections.sort(nanos);
        long p95Millis = nanos.get((int) Math.ceil(nanos.size() * 0.95) - 1) / 1_000_000;
        assertThat(p95Millis).as("GetProduct p95 ms (serving layer, stubbed service)").isLessThan(100);
    }

    private static ResolvedBundleDto bundle(String name) {
        return new ResolvedBundleDto(5L, 50L, "BND-1", name, 1, null, null, List.of());
    }

    /** Service-level tenant scoping for the version-pinned reads that back GetProduct / ListSellableProducts. */
    @org.junit.jupiter.api.Nested
    @ExtendWith(MockitoExtension.class)
    class ServiceTenantScope {
        @Mock CatalogVersionRepository versions;
        @Mock CatalogVersionProductRepository entries;
        @Mock ProductRepository products;
        @Mock com.opencrm.common.event.OutboxEventPublisher outbox;
        @Mock CatalogPublishLock lock;
        @InjectMocks CatalogPublishService service;

        @org.junit.jupiter.api.Test
        @DisplayName("Cross-tenant: published product and list reads resolve the version by (uuid, tenant) and miss")
        void foreignVersionIsInvisible() {
            when(versions.findByUuidAndTenantIdAndDeletedFalse("foreign", null)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getPublishedProduct("foreign", 7L)).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> service.listPublishedProducts("foreign")).isInstanceOf(ResourceNotFoundException.class);
            org.mockito.Mockito.verifyNoInteractions(entries);
        }
    }
}
