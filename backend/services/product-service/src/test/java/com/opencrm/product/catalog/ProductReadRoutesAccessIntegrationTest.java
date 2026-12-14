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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-987: route-level tenant and credential coverage for {@code GET products/search}, {@code GET products/sku/{sku}}
 * and {@code GET catalog/versions/{id}/pin}, against the real schema, service and security chain. Reads are gated by
 * the baseline "authenticated" rule only (CatalogWriteRoleRules covers writes), so the caller gate that applies here
 * is a missing token (401), not a role (403).
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ProductReadRoutesAccessIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class ProductReadRoutesAccessIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @org.springframework.cache.annotation.EnableCaching
    @EntityScan(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @EnableJpaRepositories(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @ComponentScan(basePackages = {"com.opencrm.product.catalog",
            "com.opencrm.product.config", "com.opencrm.product.security"},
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
    private String marker;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        caches.getCacheNames().forEach(name -> caches.getCache(name).clear());
        tenantA = "tenant-a-" + UUID.randomUUID();
        tenantB = "tenant-b-" + UUID.randomUUID();
        marker = "zq" + UUID.randomUUID().toString().replace("-", "");
    }

    // ----- GET /api/v1/products/search -----

    @Test
    void searchWithoutATokenIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/products/search?q=" + marker)).andExpect(status().isUnauthorized());
    }

    // ----- GET /api/v1/products/sku/{sku} -----

    @Test
    void anotherTenantCannotGetTheProductBySku() throws Exception {
        product(tenantA, marker + "-A");

        read(tenantA, "/api/v1/products/sku/" + marker + "-A").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value(marker + "-A"));
        read(tenantB, "/api/v1/products/sku/" + marker + "-A").andExpect(status().isNotFound());
    }

    @Test
    void aCachedSkuLookupIsNotServedToAnotherTenant() throws Exception {
        product(tenantA, marker + "-A");

        read(tenantA, "/api/v1/products/sku/" + marker + "-A").andExpect(status().isOk());
        read(tenantB, "/api/v1/products/sku/" + marker + "-A").andExpect(status().isNotFound());
    }

    @Test
    void theSameSkuInTwoTenantsResolvesToEachCallersOwnProduct() throws Exception {
        Product a = product(tenantA, marker + "-S");
        Product b = product(tenantB, marker + "-S");

        read(tenantA, "/api/v1/products/sku/" + marker + "-S").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(a.getId()));
        read(tenantB, "/api/v1/products/sku/" + marker + "-S").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(b.getId()));
    }

    @Test
    void skuLookupWithoutATokenIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/products/sku/" + marker)).andExpect(status().isUnauthorized());
    }

    // ----- GET /api/v1/catalog/versions/{versionId}/pin -----

    /**
     * The pin route answers 200 with {@code resolvable=false} for a version the caller's tenant does not own (that is
     * its contract, not a 404), and must reveal nothing about the other tenant's version.
     */
    @Test
    void anotherTenantsCatalogVersionDoesNotResolve() throws Exception {
        product(tenantA, marker + "-A");
        String versionA = publish(tenantA);

        read(tenantA, "/api/v1/catalog/versions/" + versionA + "/pin").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resolvable").value(true))
                .andExpect(jsonPath("$.data.productCount").value(1));
        var response = read(tenantB, "/api/v1/catalog/versions/" + versionA + "/pin").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resolvable").value(false))
                .andExpect(jsonPath("$.data.productCount").value(0))
                .andExpect(jsonPath("$.data.versionNumber").doesNotExist())
                .andExpect(jsonPath("$.data.publishedAt").doesNotExist())
                .andReturn().getResponse();
        org.assertj.core.api.Assertions.assertThat(response.getHeader(HttpHeaders.ETAG)).isNull();
    }

    @Test
    void catalogPinWithoutATokenIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/catalog/versions/" + UUID.randomUUID() + "/pin"))
                .andExpect(status().isUnauthorized());
    }

    private Product product(String tenantId, String sku) {
        return products.saveAndFlush(Product.builder()
                .sku(sku)
                .name(sku + " name")
                .productType(ProductType.CUSTOM)
                .category(ProductCategory.SUBSCRIPTION)
                .status(ProductStatus.ACTIVE)
                .tenantId(tenantId)
                .build());
    }

    private String publish(String tenantId) throws Exception {
        String body = mvc.perform(post("/api/v1/catalog/publish").contentType(MediaType.APPLICATION_JSON).content("")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenantId(tenantId).bearer()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data.versionId");
    }

    /** A reader with the lowest seller role: what is under test is the tenant, never the role. */
    private ResultActions read(String tenantId, String path) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,
                TestTokens.user("reader", "CPQ.User").tenantId(tenantId).bearer()));
    }
}
