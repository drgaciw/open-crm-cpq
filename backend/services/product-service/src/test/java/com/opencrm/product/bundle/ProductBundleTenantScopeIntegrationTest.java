package com.opencrm.product.bundle;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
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
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-954: tenant scoping and item ownership on the product-bundle routes, against the real schema and security chain.
 * Every test works in its own tenants. Calls from another tenant carry the Admin role, so a refusal is never a 403.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ProductBundleTenantScopeIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class ProductBundleTenantScopeIntegrationTest {

    private static final String BASE = "/api/v1/product-bundles";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));
    }

    /** Same slice as {@code BundleStructureIntegrationTest}. */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @EnableJpaRepositories(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @ComponentScan(basePackages = {"com.opencrm.product.bundle", "com.opencrm.product.catalog",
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
    private ProductBundleRepository bundles;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;
    private String tenantA;
    private String tenantB;
    private Product rootA;
    private Product seatA;
    private long bundleA;
    private long itemA;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        tenantA = "tenant-a-" + UUID.randomUUID();
        tenantB = "tenant-b-" + UUID.randomUUID();
        rootA = product(tenantA, "ROOT");
        seatA = product(tenantA, "SEAT");
        bundleA = bundle(tenantA, rootA);
        itemA = addItem(tenantA, bundleA, seatA);
    }

    // ----- reads -----

    @Test
    void anotherTenantCannotGetTheBundle() throws Exception {
        send(tenantB, get(BASE + "/" + bundleA)).andExpect(status().isNotFound());
        send(tenantA, get(BASE + "/" + bundleA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1));
    }

    @Test
    void anotherTenantCannotGetBundlesByProduct() throws Exception {
        send(tenantB, get(BASE + "/product/" + rootA.getId())).andExpect(status().isNotFound());
        send(tenantA, get(BASE + "/product/" + rootA.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(bundleA));
    }

    @Test
    void listReturnsOnlyTheCallersTenantBundles() throws Exception {
        long bundleB = bundle(tenantB, product(tenantB, "ROOT"));

        assertThat(listedIds(tenantA)).containsExactly(bundleA);
        assertThat(listedIds(tenantB)).containsExactly(bundleB);
    }

    @Test
    void aCallerWithoutATenantSeesOnlyBundlesWithoutATenant() throws Exception {
        Product untenantedRoot = product(null, "ROOT-" + UUID.randomUUID());
        long untenanted = bundles.saveAndFlush(ProductBundle.builder()
                .productId(untenantedRoot.getId()).name(untenantedRoot.getSku() + " bundle").build()).getId();

        assertThat(listedIds(null)).contains(untenanted).doesNotContain(bundleA);
        assertThat(listedIds(tenantA)).containsExactly(bundleA);
        send(null, get(BASE + "/" + untenanted)).andExpect(status().isOk());
        send(null, get(BASE + "/" + bundleA)).andExpect(status().isNotFound());
        send(tenantA, get(BASE + "/" + untenanted)).andExpect(status().isNotFound());
    }

    @Test
    void theListPagesAndSortsWithinTheCallersTenant() throws Exception {
        long alpha = bundle(tenantA, product(tenantA, "ALPHA"));
        bundle(tenantB, product(tenantB, "BETA"));
        long zulu = bundle(tenantA, product(tenantA, "ZULU"));

        // setUp's bundle is "ROOT bundle", so the name order is ALPHA, ROOT, ZULU.
        send(tenantA, get(BASE + "?page=0&size=2&sort=name,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.content[0].id").value(alpha))
                .andExpect(jsonPath("$.data.content[1].id").value(bundleA));
        send(tenantA, get(BASE + "?page=1&size=2&sort=name,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].id").value(zulu));
    }

    @Test
    void lookupByAnUnknownProductIsNotFound() throws Exception {
        send(tenantA, get(BASE + "/product/" + Long.MAX_VALUE)).andExpect(status().isNotFound());
    }

    @Test
    void aBundleWhoseParentProductIsDeletedReadsAsNotFound() throws Exception {
        jdbc.update("UPDATE product.products SET is_deleted = TRUE WHERE id = ?", rootA.getId());

        send(tenantA, get(BASE + "/" + bundleA)).andExpect(status().isNotFound());
        send(tenantA, get(BASE + "/product/" + rootA.getId())).andExpect(status().isNotFound());
        assertThat(listedIds(tenantA)).isEmpty();
        refusedWithoutEffect(tenantA, delete(BASE + "/" + bundleA), "");
    }

    // ----- writes: 404, nothing written, nothing published -----

    @Test
    void anotherTenantCannotCreateABundleOnTheProduct() throws Exception {
        refusedWithoutEffect(tenantB, post(BASE), "{\"productId\":" + rootA.getId() + ",\"name\":\"other\"}");
    }

    @Test
    void anotherTenantCannotUpdateTheBundle() throws Exception {
        refusedWithoutEffect(tenantB, put(BASE + "/" + bundleA), "{\"name\":\"renamed\"}");
    }

    @Test
    void anotherTenantCannotUpdateAnItem() throws Exception {
        refusedWithoutEffect(tenantB, put(BASE + "/" + bundleA + "/items/" + itemA),
                "{\"quantity\":9,\"optional\":true,\"sortOrder\":4}");
    }

    @Test
    void anotherTenantCannotAddAnItem() throws Exception {
        refusedWithoutEffect(tenantB, post(BASE + "/" + bundleA + "/items"), itemBody(product(tenantB, "OTHER")));
    }

    @Test
    void anotherTenantCannotRemoveAnItem() throws Exception {
        refusedWithoutEffect(tenantB, delete(BASE + "/" + bundleA + "/items/" + itemA), "");
    }

    @Test
    void anotherTenantCannotDeleteTheBundle() throws Exception {
        refusedWithoutEffect(tenantB, delete(BASE + "/" + bundleA), "");
    }

    @Test
    void anItemCannotReferenceAnotherTenantsProduct() throws Exception {
        long bundleB = bundle(tenantB, product(tenantB, "ROOT"));

        refusedWithoutEffect(tenantB, post(BASE + "/" + bundleB + "/items"), itemBody(seatA));
    }

    // ----- item ownership -----

    @Test
    void removeItemRefusesAnItemOfAnotherBundle() throws Exception {
        long otherBundle = bundle(tenantA, product(tenantA, "SECOND"));

        refusedWithoutEffect(tenantA, delete(BASE + "/" + otherBundle + "/items/" + itemA), "");
    }

    @Test
    void removeItemRefusesAnotherTenantsItemThroughTheCallersOwnBundle() throws Exception {
        long bundleB = bundle(tenantB, product(tenantB, "ROOT"));

        refusedWithoutEffect(tenantB, delete(BASE + "/" + bundleB + "/items/" + itemA), "");
    }

    // ----- the owning tenant keeps every write -----

    @Test
    void theOwningTenantCanStillWrite() throws Exception {
        send(tenantA, put(BASE + "/" + bundleA), "{\"name\":\"renamed\"}").andExpect(status().isOk());
        send(tenantA, put(BASE + "/" + bundleA + "/items/" + itemA),
                "{\"quantity\":2,\"optional\":true,\"sortOrder\":1}").andExpect(status().isOk());
        send(tenantA, delete(BASE + "/" + bundleA + "/items/" + itemA), "").andExpect(status().isNoContent());
        send(tenantA, delete(BASE + "/" + bundleA), "").andExpect(status().isNoContent());
        send(tenantA, get(BASE + "/" + bundleA)).andExpect(status().isNotFound());
    }

    // ----- helpers -----

    private void refusedWithoutEffect(String tenantId, MockHttpServletRequestBuilder request, String body)
            throws Exception {
        List<String> before = stored();

        send(tenantId, request, body).andExpect(status().isNotFound());

        assertThat(stored()).isEqualTo(before);
    }

    /** Every bundle, bundle item and outbox row, so any write or publish shows up. */
    private List<String> stored() {
        return jdbc.queryForList("""
                SELECT row_to_json(b)::text FROM product.product_bundles b
                UNION ALL SELECT row_to_json(i)::text FROM product.product_bundle_items i
                UNION ALL SELECT row_to_json(o)::text FROM product.outbox_events o
                ORDER BY 1
                """, String.class);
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

    private long bundle(String tenantId, Product parent) throws Exception {
        String body = send(tenantId, post(BASE),
                "{\"productId\":" + parent.getId() + ",\"name\":\"" + parent.getSku() + " bundle\"}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.data.id")).longValue();
    }

    private long addItem(String tenantId, long bundle, Product component) throws Exception {
        send(tenantId, post(BASE + "/" + bundle + "/items"), itemBody(component)).andExpect(status().isOk());
        return jdbc.queryForObject(
                "SELECT id FROM product.product_bundle_items WHERE bundle_id = ? AND NOT is_deleted", Long.class,
                bundle);
    }

    private static String itemBody(Product component) {
        return "{\"productId\":" + component.getId() + ",\"quantity\":1,\"optional\":false,\"sortOrder\":0}";
    }

    private List<Long> listedIds(String tenantId) throws Exception {
        String body = send(tenantId, get(BASE + "?size=200"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(body, "$.data.content[*].id");
        assertThat((Integer) JsonPath.read(body, "$.data.totalElements")).isEqualTo(ids.size());
        return ids.stream().map(number -> number.longValue()).toList();
    }

    private ResultActions send(String tenantId, MockHttpServletRequestBuilder request) throws Exception {
        return send(tenantId, request, "");
    }

    /** A null tenant is an app-only service token, the only caller that has no tenant (DRG-995). */
    private ResultActions send(String tenantId, MockHttpServletRequestBuilder request, String body) throws Exception {
        String bearer = tenantId == null
                ? TestTokens.service("catalog").bearer()
                : TestTokens.user("alice", "Admin").tenantId(tenantId).bearer();
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, bearer));
    }
}
