package com.opencrm.product.catalog;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-988: tenant scoping of the product list and search routes, against the real schema, services and security
 * chain. A tenant caller sees only its own rows, a caller without a tenant sees only rows without one. Product reads
 * are gated by the authenticated baseline (CatalogWriteRoleRules covers writes only), so the token carries the
 * lowest seller role and what is under test is the tenant.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ProductSearchListTenantScopeIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class ProductSearchListTenantScopeIntegrationTest {

    private static final String PRODUCTS = "/api/v1/products";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @org.springframework.cache.annotation.EnableCaching
    @EntityScan(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @EnableJpaRepositories(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @ComponentScan(basePackages = {"com.opencrm.product.catalog", "com.opencrm.product.config",
            "com.opencrm.product.security"},
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*Test(\\$.*)?"))
    @Import({TestJwtDecoderConfiguration.class, OutboxEventPublisher.class})
    static class App {
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=product");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ProductRepository products;
    @Autowired
    private CacheManager caches;

    private MockMvc mvc;
    private String tenantA;
    private String tenantB;
    private String tenantC;
    private String marker;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        caches.getCacheNames().forEach(name -> caches.getCache(name).clear());
        tenantA = "tenant-a-" + UUID.randomUUID();
        tenantB = "tenant-b-" + UUID.randomUUID();
        tenantC = "tenant-c-" + UUID.randomUUID();
        marker = "zq" + UUID.randomUUID().toString().replace("-", "");
    }

    // ----- GET /api/v1/products/search -----

    @Test
    void searchReturnsOnlyTheCallersTenantRows() throws Exception {
        product(tenantA, marker + "-A", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);
        product(tenantB, marker + "-B", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);

        assertThat(skus(tenantA, PRODUCTS + "/search?q=" + marker)).containsExactly(marker + "-A");
        assertThat(skus(tenantB, PRODUCTS + "/search?q=" + marker)).containsExactly(marker + "-B");
        assertThat(totalElements(tenantA, PRODUCTS + "/search?q=" + marker)).isEqualTo(1);
    }

    @Test
    void searchForATenantWithNoMatchIsEmpty() throws Exception {
        product(tenantA, marker + "-A", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);

        assertThat(skus(tenantC, PRODUCTS + "/search?q=" + marker)).isEmpty();
        assertThat(totalElements(tenantC, PRODUCTS + "/search?q=" + marker)).isZero();
    }

    @Test
    void searchKeepsItsFiltersAndPagingWithinTheTenant() throws Exception {
        for (int i = 0; i < 3; i++) {
            product(tenantA, marker + "-A" + i, ProductType.CUSTOM, ProductCategory.LICENSE, ProductStatus.ACTIVE);
        }
        product(tenantA, marker + "-Ad", ProductType.CUSTOM, ProductCategory.LICENSE, ProductStatus.DRAFT);
        product(tenantB, marker + "-B", ProductType.CUSTOM, ProductCategory.LICENSE, ProductStatus.ACTIVE);

        product(tenantA, marker + "-Ah", ProductType.HARDWARE, ProductCategory.LICENSE, ProductStatus.ACTIVE);
        String path = PRODUCTS + "/search?q=" + marker + "&productType=CUSTOM&category=LICENSE&status=ACTIVE&size=2&sort=sku";
        assertThat(skus(tenantA, path)).containsExactly(marker + "-A0", marker + "-A1");
        assertThat(totalElements(tenantA, path)).isEqualTo(3);
        assertThat(skus(tenantA, path + "&page=1")).containsExactly(marker + "-A2");
    }

    @Test
    void searchByACallerWithoutATenantSeesOnlyProductsWithoutATenant() throws Exception {
        product(null, marker + "-U", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);
        product(tenantA, marker + "-A", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);

        assertThat(skus(null, PRODUCTS + "/search?q=" + marker)).containsExactly(marker + "-U");
        assertThat(skus(tenantA, PRODUCTS + "/search?q=" + marker)).containsExactly(marker + "-A");
    }

    @Test
    void aUserWithoutATenantIsRefusedOnSearchAndList() throws Exception {
        product(null, marker + "-U", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);

        for (String tid : new String[]{" ", ""}) {
            for (String path : new String[]{PRODUCTS + "/search?q=" + marker, PRODUCTS + "?size=200"}) {
                mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,
                                TestTokens.user("reader", "CPQ.User").tenantId(tid).bearer()))
                        .andExpect(status().isForbidden());
            }
        }
    }

    // ----- GET /api/v1/products -----

    @Test
    void listReturnsOnlyTheCallersTenantRows() throws Exception {
        product(tenantA, marker + "-A", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);
        product(tenantB, marker + "-B", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);

        assertThat(skus(tenantA, PRODUCTS + "?size=200")).containsExactly(marker + "-A");
        assertThat(skus(tenantB, PRODUCTS + "?size=200")).containsExactly(marker + "-B");
        assertThat(totalElements(tenantA, PRODUCTS + "?size=200")).isEqualTo(1);
        assertThat(skus(tenantC, PRODUCTS + "?size=200")).isEmpty();
    }

    @Test
    void listFiltersStayWithinTheTenant() throws Exception {
        product(tenantA, marker + "-A1", ProductType.HARDWARE, ProductCategory.SERVICES, ProductStatus.RETIRED);
        product(tenantA, marker + "-A2", ProductType.TRAINING, ProductCategory.SUPPORT, ProductStatus.DEPRECATED);
        product(tenantB, marker + "-B1", ProductType.HARDWARE, ProductCategory.SERVICES, ProductStatus.RETIRED);

        assertThat(skus(tenantA, PRODUCTS + "?productType=HARDWARE&size=200")).containsExactly(marker + "-A1");
        assertThat(skus(tenantA, PRODUCTS + "?category=SUPPORT&size=200")).containsExactly(marker + "-A2");
        assertThat(skus(tenantA, PRODUCTS + "?status=RETIRED&size=200")).containsExactly(marker + "-A1");
        assertThat(skus(tenantB, PRODUCTS + "?productType=TRAINING&size=200")).isEmpty();
        assertThat(skus(tenantB, PRODUCTS + "?status=DEPRECATED&size=200")).isEmpty();
    }

    @Test
    void listPagingCountsOnlyTheCallersTenantRows() throws Exception {
        for (int i = 0; i < 3; i++) {
            product(tenantA, marker + "-A" + i, ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);
        }
        product(tenantB, marker + "-B", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);

        assertThat(skus(tenantA, PRODUCTS + "?size=2&sort=sku")).containsExactly(marker + "-A0", marker + "-A1");
        assertThat(totalElements(tenantA, PRODUCTS + "?size=2&sort=sku")).isEqualTo(3);
        assertThat(skus(tenantA, PRODUCTS + "?size=2&page=1&sort=sku")).containsExactly(marker + "-A2");
    }

    @Test
    void listByACallerWithoutATenantSeesOnlyProductsWithoutATenant() throws Exception {
        product(null, marker + "-U", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);
        product(tenantA, marker + "-A", ProductType.CUSTOM, ProductCategory.SUBSCRIPTION, ProductStatus.ACTIVE);

        assertThat(skus(null, PRODUCTS + "?size=200")).contains(marker + "-U").doesNotContain(marker + "-A");
        assertThat(skus(tenantA, PRODUCTS + "?size=200")).doesNotContain(marker + "-U");
    }

    // ----- helpers -----

    private Product product(String tenantId, String sku, ProductType type, ProductCategory category,
                            ProductStatus status) {
        return products.saveAndFlush(Product.builder()
                .sku(sku)
                .name(sku + " name")
                .productType(type)
                .category(category)
                .status(status)
                .tenantId(tenantId)
                .build());
    }

    private List<String> skus(String tenantId, String path) throws Exception {
        return JsonPath.read(read(tenantId, path), "$.data.content[*].sku");
    }

    private int totalElements(String tenantId, String path) throws Exception {
        return JsonPath.read(read(tenantId, path), "$.data.totalElements");
    }

    /** A null tenant is an app-only service token, the only caller that has no tenant (DRG-995). */
    private String read(String tenantId, String path) throws Exception {
        String bearer = tenantId == null
                ? TestTokens.service("catalog").bearer()
                : TestTokens.user("reader", "CPQ.User").tenantId(tenantId).bearer();
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }
}
