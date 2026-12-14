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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-420 / BC-01-03: ComposeBundle, ResolveBundle and BundleComposed against the real schema, security chain and
 * published catalog versions. Every test works in its own tenants, so no cleanup is needed between tests.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = BundleStructureIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class BundleStructureIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));
    }

    /**
     * Not {@code ProductServiceApplication}: it scans {@code com.opencrm.security}, which on the test classpath also
     * picks up a security test-jar application that excludes JPA.
     */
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
    private JdbcTemplate jdbc;

    private MockMvc mvc;
    private String tenantA;
    private String tenantB;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        tenantA = "tenant-a-" + UUID.randomUUID();
        tenantB = "tenant-b-" + UUID.randomUUID();
    }

    // ----- AC1: components reference Products by Sku and version -----

    @Test
    void composeStoresComponentsBySkuAndCatalogVersionAndEmitsBundleComposed() throws Exception {
        Product root = product(tenantA, "ROOT");
        product(tenantA, "SEAT");
        product(tenantA, "SUPPORT");
        long bundle = bundle(tenantA, root);
        String version = publish(tenantA);

        compose(tenantA, bundle,
                component("SEAT", version, true, 1, 10, 5),
                component("SUPPORT", version, false, 0, 1, 1))
                .andExpect(status().isOk());

        resolve(tenantA, bundle)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value("ROOT"))
                .andExpect(jsonPath("$.data.components.length()").value(2))
                .andExpect(jsonPath("$.data.components[0].sku").value("SEAT"))
                .andExpect(jsonPath("$.data.components[0].catalogVersionId").value(version))
                .andExpect(jsonPath("$.data.components[0].catalogVersionNumber").value(1))
                .andExpect(jsonPath("$.data.components[0].required").value(true))
                .andExpect(jsonPath("$.data.components[0].quantity").value(5))
                .andExpect(jsonPath("$.data.components[0].minQuantity").value(1))
                .andExpect(jsonPath("$.data.components[0].maxQuantity").value(10))
                .andExpect(jsonPath("$.data.components[1].sku").value("SUPPORT"))
                .andExpect(jsonPath("$.data.components[1].required").value(false))
                .andExpect(jsonPath("$.data.components[1].minQuantity").value(0));

        assertThat(outboxTopics(bundle)).contains("cpq.product.bundle.composed",
                "cpq.product.bundle.structure.changed");
    }

    @Test
    void recomposeReplacesTheWholeStructure() throws Exception {
        Product root = product(tenantA, "ROOT");
        product(tenantA, "SEAT");
        product(tenantA, "SUPPORT");
        long bundle = bundle(tenantA, root);
        String version = publish(tenantA);

        compose(tenantA, bundle, component("SEAT", version, true, 1, 2, 1)).andExpect(status().isOk());
        compose(tenantA, bundle, component("SUPPORT", version, true, 1, 1, 1)).andExpect(status().isOk());

        resolve(tenantA, bundle)
                .andExpect(jsonPath("$.data.components.length()").value(1))
                .andExpect(jsonPath("$.data.components[0].sku").value("SUPPORT"));
    }

    @Test
    void composeRefusesUnknownSkuUnknownVersionAndBadCardinality() throws Exception {
        Product root = product(tenantA, "ROOT");
        product(tenantA, "SEAT");
        product(tenantA, "OTHER");
        long bundle = bundle(tenantA, root);
        String version = publish(tenantA);

        refused(compose(tenantA, bundle, component("NOPE", version, true, 1, 1, 1)),
                "BUNDLE_COMPONENT_NOT_PUBLISHED");
        refused(compose(tenantA, bundle, component("SEAT", UUID.randomUUID().toString(), true, 1, 1, 1)),
                "BUNDLE_COMPONENT_NOT_PUBLISHED");
        // required with min 0
        refused(compose(tenantA, bundle, component("SEAT", version, true, 0, 1, 1)), "BUNDLE_INVALID_CARDINALITY");
        // quantity above max
        refused(compose(tenantA, bundle, component("SEAT", version, true, 1, 2, 3)), "BUNDLE_INVALID_CARDINALITY");
        // min above max
        refused(compose(tenantA, bundle, component("SEAT", version, false, 3, 2, 2)), "BUNDLE_INVALID_CARDINALITY");
        refused(compose(tenantA, bundle, component("SEAT", version, true, 1, 1, 1),
                component("SEAT", version, true, 1, 1, 1)), "BUNDLE_DUPLICATE_COMPONENT");
        // bundle-level cardinality: more components than maxItems allows
        refused(composeBody(tenantA, bundle, "{\"maxItems\":1,\"components\":["
                + component("SEAT", version, true, 1, 1, 1) + ","
                + component("OTHER", version, false, 0, 1, 1) + "]}"), "BUNDLE_INVALID_ITEM_LIMITS");

        resolve(tenantA, bundle).andExpect(jsonPath("$.data.components.length()").value(0));
    }

    @Test
    void itemUpdateCannotLeaveTheComposedCardinality() throws Exception {
        Product root = product(tenantA, "ROOT");
        product(tenantA, "SEAT");
        long bundle = bundle(tenantA, root);
        String version = publish(tenantA);
        compose(tenantA, bundle, component("SEAT", version, true, 1, 2, 1)).andExpect(status().isOk());
        long item = jdbc.queryForObject(
                "SELECT id FROM product.product_bundle_items WHERE bundle_id = ? AND NOT is_deleted", Long.class,
                bundle);

        refused(send(tenantA, put("/api/v1/product-bundles/" + bundle + "/items/" + item),
                "{\"quantity\":3,\"optional\":false,\"sortOrder\":0}", "Admin"), "BUNDLE_INVALID_CARDINALITY");
    }

    // ----- AC2 / AC3: ResolveBundle expands the tree; nesting up to 3 bundle levels -----

    @Test
    void resolveExpandsThreeNestedLevels() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l3, component("LEAF", nest.version, true, 1, 1, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l2, component("L3", nest.version, true, 1, 1, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l1, component("L2", nest.version, true, 1, 4, 2)).andExpect(status().isOk());

        resolve(tenantA, nest.l1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.level").value(1))
                .andExpect(jsonPath("$.data.components[0].sku").value("L2"))
                .andExpect(jsonPath("$.data.components[0].bundle.level").value(2))
                .andExpect(jsonPath("$.data.components[0].bundle.components[0].sku").value("L3"))
                .andExpect(jsonPath("$.data.components[0].bundle.components[0].bundle.level").value(3))
                .andExpect(jsonPath("$.data.components[0].bundle.components[0].bundle.components[0].sku")
                        .value("LEAF"))
                .andExpect(jsonPath("$.data.components[0].bundle.components[0].bundle.components[0].bundle")
                        .doesNotExist());
    }

    @Test
    void aFourthLevelIsRefusedWhenComposedFromTheTop() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l4, component("LEAF", nest.version, true, 1, 1, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l3, component("L4", nest.version, true, 1, 1, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l2, component("L3", nest.version, true, 1, 1, 1)).andExpect(status().isOk());

        refused(compose(tenantA, nest.l1, component("L2", nest.version, true, 1, 1, 1)), "BUNDLE_DEPTH_EXCEEDED");
    }

    @Test
    void aFourthLevelIsRefusedWhenComposedUnderneathAnExistingTree() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, true, 1, 1, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l2, component("L3", nest.version, true, 1, 1, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l4, component("LEAF", nest.version, true, 1, 1, 1)).andExpect(status().isOk());

        refused(compose(tenantA, nest.l3, component("L4", nest.version, true, 1, 1, 1)), "BUNDLE_DEPTH_EXCEEDED");
    }

    @Test
    void cyclesAreRefused() throws Exception {
        Nest nest = nest();
        refused(compose(tenantA, nest.l1, component("L1", nest.version, true, 1, 1, 1)), "BUNDLE_CYCLE");
        compose(tenantA, nest.l1, component("L2", nest.version, true, 1, 1, 1)).andExpect(status().isOk());
        refused(compose(tenantA, nest.l2, component("L1", nest.version, true, 1, 1, 1)), "BUNDLE_CYCLE");
    }

    @Test
    void resolveRefusesAnItemAddedWithoutSkuAndVersion() throws Exception {
        Product root = product(tenantA, "ROOT");
        Product seat = product(tenantA, "SEAT");
        long bundle = bundle(tenantA, root);
        send(tenantA, post("/api/v1/product-bundles/" + bundle + "/items"),
                "{\"productId\":" + seat.getId() + ",\"quantity\":1,\"optional\":false,\"sortOrder\":0}", "Admin").andExpect(status().isOk());

        resolve(tenantA, bundle)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_COMPONENT_UNPINNED"));
    }

    // ----- Cross-tenant negatives (DoD C17 / P03) and authorization -----

    @Test
    void anotherTenantCannotComposeOrResolveTheBundle() throws Exception {
        Product root = product(tenantA, "ROOT");
        product(tenantA, "SEAT");
        long bundle = bundle(tenantA, root);
        String versionA = publish(tenantA);
        compose(tenantA, bundle, component("SEAT", versionA, true, 1, 1, 1)).andExpect(status().isOk());
        product(tenantB, "SEAT");
        String versionB = publish(tenantB);

        resolve(tenantB, bundle).andExpect(status().isNotFound());
        compose(tenantB, bundle, component("SEAT", versionB, true, 1, 1, 1)).andExpect(status().isNotFound());

        resolve(tenantA, bundle)
                .andExpect(jsonPath("$.data.components[0].catalogVersionId").value(versionA));
    }

    @Test
    void resolveEtagIsTenantScopedAndAnotherTenantNeverGetsNotModified() throws Exception {
        Product root = product(tenantA, "ROOT");
        product(tenantA, "SEAT");
        long bundle = bundle(tenantA, root);
        String versionA = publish(tenantA);
        compose(tenantA, bundle, component("SEAT", versionA, true, 1, 1, 1)).andExpect(status().isOk());

        String etag = resolve(tenantA, bundle).andExpect(status().isOk())
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).startsWith("W/\"");
        assertThat(resolveConditional(tenantA, bundle, etag).andExpect(status().isNotModified()).andReturn()
                .getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo(etag);

        // Tenant B presenting tenant A's ETag (or *) gets 404, never 304, and no ETag for A's row.
        for (String presented : List.of(etag, "*")) {
            var response = resolveConditional(tenantB, bundle, presented).andExpect(status().isNotFound())
                    .andReturn().getResponse();
            assertThat(response.getHeader(HttpHeaders.ETAG)).isNull();
        }
    }

    @Test
    void aBundleCannotReferenceAnotherTenantsCatalogVersion() throws Exception {
        product(tenantA, "SEAT");
        String versionA = publish(tenantA);
        Product rootB = product(tenantB, "ROOT");
        long bundleB = bundle(tenantB, rootB);

        refused(compose(tenantB, bundleB, component("SEAT", versionA, true, 1, 1, 1)),
                "BUNDLE_COMPONENT_NOT_PUBLISHED");
    }

    @Test
    void composeIsAdminOnlyAndBothRoutesNeedAToken() throws Exception {
        long bundle = bundle(tenantA, product(tenantA, "ROOT"));
        String body = "{\"components\":[]}";

        send(tenantA, put("/api/v1/product-bundles/" + bundle + "/structure"), body, "CPQ.User")
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/product-bundles/" + bundle + "/structure")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/product-bundles/" + bundle + "/resolve")).andExpect(status().isUnauthorized());
    }

    // ----- helpers -----

    private record Nest(long l1, long l2, long l3, long l4, String version) {
    }

    private Nest nest() throws Exception {
        long l1 = bundle(tenantA, product(tenantA, "L1"));
        long l2 = bundle(tenantA, product(tenantA, "L2"));
        long l3 = bundle(tenantA, product(tenantA, "L3"));
        long l4 = bundle(tenantA, product(tenantA, "L4"));
        product(tenantA, "LEAF");
        return new Nest(l1, l2, l3, l4, publish(tenantA));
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
        String body = send(tenantId, post("/api/v1/product-bundles"),
                "{\"productId\":" + parent.getId() + ",\"name\":\"" + parent.getSku() + " bundle\"}", "Admin")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.data.id")).longValue();
    }

    private String publish(String tenantId) throws Exception {
        String body = send(tenantId, post("/api/v1/catalog/publish"), "", "Admin")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data.versionId");
    }

    private static String component(String sku, String version, boolean required, int min, int max, int quantity) {
        return ("{\"sku\":\"%s\",\"catalogVersionId\":\"%s\",\"required\":%s,"
                + "\"minQuantity\":%d,\"maxQuantity\":%d,\"quantity\":%d}")
                .formatted(sku, version, required, min, max, quantity);
    }

    private ResultActions compose(String tenantId, long bundle, String... components) throws Exception {
        return composeBody(tenantId, bundle, "{\"components\":[" + String.join(",", components) + "]}");
    }

    private ResultActions composeBody(String tenantId, long bundle, String body) throws Exception {
        return send(tenantId, put("/api/v1/product-bundles/" + bundle + "/structure"), body, "Admin");
    }

    private static void refused(ResultActions result, String code) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value(code));
    }

    private ResultActions resolve(String tenantId, long bundle) throws Exception {
        return mvc.perform(get("/api/v1/product-bundles/" + bundle + "/resolve")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("reader", "CPQ.User").tenantId(tenantId).bearer()));
    }

    private ResultActions resolveConditional(String tenantId, long bundle, String ifNoneMatch) throws Exception {
        return mvc.perform(get("/api/v1/product-bundles/" + bundle + "/resolve")
                .header(HttpHeaders.IF_NONE_MATCH, ifNoneMatch)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("reader", "CPQ.User").tenantId(tenantId).bearer()));
    }

    private ResultActions send(String tenantId, MockHttpServletRequestBuilder request, String body, String role)
            throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", role).tenantId(tenantId).bearer()));
    }

    private List<String> outboxTopics(long bundle) {
        String uuid = jdbc.queryForObject("SELECT uuid FROM product.product_bundles WHERE id = ?", String.class, bundle);
        return jdbc.queryForList("SELECT topic FROM product.outbox_events WHERE aggregate_id IN (?, ?)",
                String.class, uuid, String.valueOf(bundle));
    }
}
