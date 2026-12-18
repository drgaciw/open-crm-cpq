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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-968: the create and add-item routes apply the same structure rules as ComposeBundle (one live bundle per
 * product, depth, cycles), and resolve and compose are bounded. Every test works in its own tenants.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = BundleStructureRulesIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class BundleStructureRulesIntegrationTest {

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
    private BundleItemRepository items;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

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

    // ----- create applies the structure rules -----

    @Test
    void createRefusesABundleThatWouldAddAFourthLevelToAnExistingTree() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l2, component("L3", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l3, component("LEAF", nest.version, 1)).andExpect(status().isOk());

        createRaw(tenantA, productId(tenantA, "LEAF")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_DEPTH_EXCEEDED"));
        resolve(tenantA, nest.l1).andExpect(status().isOk());
    }

    @Test
    void createRefusesASecondLiveBundleOnTheSameProduct() throws Exception {
        Product root = product(tenantA, "ROOT");
        bundle(tenantA, root);

        createRaw(tenantA, root.getId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_PRODUCT_ALREADY_HAS_BUNDLE"));
    }

    @Test
    void createAllowsANewBundleAfterTheOldOneWasDeleted() throws Exception {
        Product root = product(tenantA, "ROOT");
        long first = bundle(tenantA, root);
        send(tenantA, delete("/api/v1/product-bundles/" + first), "").andExpect(status().is2xxSuccessful());

        createRaw(tenantA, root.getId()).andExpect(status().isCreated());
    }

    @Test
    void anotherTenantCannotCreateABundleOnTheProduct() throws Exception {
        Product rootA = product(tenantA, "ROOT");
        bundle(tenantA, rootA);

        createRaw(tenantB, rootA.getId()).andExpect(status().isNotFound());
    }

    // ----- compose refuses a second bundle on a product that already has one -----

    @Test
    void composeRefusesABundleWhoseProductAlreadyHasAnotherLiveBundle() throws Exception {
        Nest nest = nest();
        // Data written before the rule existed: a second bundle on L2.
        ProductBundle duplicate = bundles.saveAndFlush(ProductBundle.builder()
                .productId(productId(tenantA, "L2")).name("duplicate").build());

        compose(tenantA, duplicate.getId(), component("LEAF", nest.version, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_PRODUCT_ALREADY_HAS_BUNDLE"));
    }

    // ----- add-item applies the structure rules -----

    @Test
    void addItemRefusesACycle() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, 1)).andExpect(status().isOk());

        addItem(tenantA, nest.l2, productId(tenantA, "L1")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_CYCLE"));
    }

    @Test
    void addItemRefusesAFourthLevel() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l2, component("L3", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l4, component("LEAF", nest.version, 1)).andExpect(status().isOk());

        addItem(tenantA, nest.l3, productId(tenantA, "L4")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_DEPTH_EXCEEDED"));
    }

    @Test
    void addItemToANestedBundleIsRefusedBecauseItWouldBreakItsParents() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l2, component("LEAF", nest.version, 1)).andExpect(status().isOk());
        Product extra = product(tenantA, "EXTRA");

        addItem(tenantA, nest.l2, extra.getId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_ITEM_REQUIRES_COMPOSE"));
        resolve(tenantA, nest.l1).andExpect(status().isOk());
    }

    @Test
    void addItemStillWorksOnABundleThatHasNoParents() throws Exception {
        Product seat = product(tenantA, "SEAT");
        long bundle = bundle(tenantA, product(tenantA, "ROOT"));

        addItem(tenantA, bundle, seat.getId()).andExpect(status().isOk());
    }

    @Test
    void addItemIsBoundedToTheComposeComponentLimit() throws Exception {
        long bundle = bundle(tenantA, product(tenantA, "ROOT"));
        for (int i = 0; i < 100; i++) {
            addItem(tenantA, bundle, product(tenantA, "C" + i).getId()).andExpect(status().isOk());
        }

        addItem(tenantA, bundle, product(tenantA, "ONE-TOO-MANY").getId()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_MAX_ITEMS_EXCEEDED"));
    }

    @Test
    void anotherTenantCannotAddItemsToTheBundle() throws Exception {
        long bundle = bundle(tenantA, product(tenantA, "ROOT"));
        Product foreign = product(tenantB, "SEAT");

        addItem(tenantB, bundle, foreign.getId()).andExpect(status().isNotFound());
        addItem(tenantA, bundle, foreign.getId()).andExpect(status().isNotFound());
    }

    // ----- bounded fan-out -----

    @Test
    void composeRefusesATreeWithMoreThanTheNodeCap() throws Exception {
        Fan fan = fan(tenantA, 100, 10);
        for (long mid : fan.mids) {
            compose(tenantA, mid, fan.leafComponents(100)).andExpect(status().isOk());
        }

        refused(compose(tenantA, fan.top, fan.midComponents()), "BUNDLE_TOO_LARGE");
    }

    @Test
    void composeRefusesAGrowthThatWouldPushAnExistingParentOverTheNodeCap() throws Exception {
        Fan fan = fan(tenantA, 100, 10);
        for (int i = 1; i < fan.mids.size(); i++) {
            compose(tenantA, fan.mids.get(i), fan.leafComponents(100)).andExpect(status().isOk());
        }
        compose(tenantA, fan.mids.get(0), fan.leafComponents(90)).andExpect(status().isOk());
        compose(tenantA, fan.top, fan.midComponents()).andExpect(status().isOk());

        refused(compose(tenantA, fan.mids.get(0), fan.leafComponents(100)), "BUNDLE_TOO_LARGE");
        resolve(tenantA, fan.top).andExpect(status().isOk());
    }

    @Test
    void aSharedChildBundleAppearsEverywhereItIsUsed() throws Exception {
        Fan fan = fan(tenantA, 3, 2);
        for (long mid : fan.mids) {
            compose(tenantA, mid, fan.leafComponents(3)).andExpect(status().isOk());
        }
        compose(tenantA, fan.top, fan.midComponents()).andExpect(status().isOk());

        resolve(tenantA, fan.top).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.components.length()").value(2))
                .andExpect(jsonPath("$.data.components[0].bundle.components.length()").value(3))
                .andExpect(jsonPath("$.data.components[1].bundle.components.length()").value(3));
    }

    @Test
    void composeStillReturnsTheResolvedStructure() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.components[0].sku").value("L2"));
    }

    // ----- nothing commits when compose fails (fix round) -----

    @Test
    void composeOverAnUnpinnedChildCommitsNothing() throws Exception {
        Nest nest = nest();
        addItem(tenantA, nest.l2, productId(tenantA, "LEAF")).andExpect(status().isOk());

        compose(tenantA, nest.l1, component("L2", nest.version, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("BUNDLE_COMPONENT_UNPINNED"));

        resolve(tenantA, nest.l1).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.components.length()").value(0));
        Long composed = jdbc.queryForObject("SELECT count(*) FROM product.outbox_events WHERE topic = ? "
                + "AND aggregate_id = ?", Long.class, "cpq.product.bundle.composed", String.valueOf(nest.l1));
        org.assertj.core.api.Assertions.assertThat(composed).isZero();
    }

    // ----- multi-parent trees, ancestors of other tenants -----

    @Test
    void aSharedChildUnderTwoParentsResolvesAndIsDepthCheckedThroughBoth() throws Exception {
        Nest nest = nest();
        // TOP(l1) -> A(l2), B(l3) ; both contain S(l4); S contains LEAF
        compose(tenantA, nest.l4, component("LEAF", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l2, component("L4", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l3, component("L4", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l1, component("L2", nest.version, 1), component("L3", nest.version, 1))
                .andExpect(status().isOk());

        resolve(tenantA, nest.l1).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.components[0].bundle.components[0].bundle.components[0].sku")
                        .value("LEAF"))
                .andExpect(jsonPath("$.data.components[1].bundle.components[0].bundle.components[0].sku")
                        .value("LEAF"));
        // S is at level 3 under both parents; a bundle below it would be level 4 through either one.
        long extra = bundle(tenantA, product(tenantA, "EXTRA"));
        String version = publish(tenantA);
        compose(tenantA, extra, component("LEAF", version, 1)).andExpect(status().isOk());
        refused(compose(tenantA, nest.l4, component("EXTRA", version, 1)), "BUNDLE_DEPTH_EXCEEDED");
    }

    @Test
    void aBundleOfAnotherTenantAboveAProductDoesNotCountForThisTenant() throws Exception {
        Product leafA = product(tenantA, "LEAF");
        // Legacy data: tenant B has a three-level chain whose bottom bundle lists tenant A's product.
        long b1 = bundle(tenantB, product(tenantB, "B1"));
        long b2 = bundle(tenantB, product(tenantB, "B2"));
        long b3 = bundle(tenantB, product(tenantB, "B3"));
        link(b1, productId(tenantB, "B2"));
        link(b2, productId(tenantB, "B3"));
        link(b3, leafA.getId());

        long bundleOnLeaf = bundle(tenantA, leafA);
        product(tenantA, "SEAT");
        addItem(tenantA, bundleOnLeaf, productId(tenantA, "SEAT")).andExpect(status().isOk());
    }

    // ----- negatives for compose and resolve -----

    @Test
    void composeAndResolveOfAnUnknownBundleAreNotFound() throws Exception {
        Nest nest = nest();
        compose(tenantA, 999_999_999L, component("LEAF", nest.version, 1)).andExpect(status().isNotFound());
        resolve(tenantA, 999_999_999L).andExpect(status().isNotFound());
    }

    @Test
    void anotherTenantCannotResolveOrComposeAndTheStructureIsUnchanged() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, 1)).andExpect(status().isOk());
        product(tenantB, "L2");
        String versionB = publish(tenantB);

        resolve(tenantB, nest.l1).andExpect(status().isNotFound());
        compose(tenantB, nest.l1, component("L2", versionB, 1)).andExpect(status().isNotFound());
        resolve(tenantA, nest.l1).andExpect(jsonPath("$.data.components.length()").value(1));
    }

    // ----- concurrency: one lock for every write path -----

    @Test
    void twoParallelComposesCannotCreateACycle() throws Exception {
        for (int round = 0; round < 5; round++) {
            tenantA = "tenant-c-" + UUID.randomUUID();
            Nest nest = nest();
            List<Integer> statuses = parallel(
                    () -> compose(tenantA, nest.l1, component("L2", nest.version, 1)),
                    () -> compose(tenantA, nest.l2, component("L1", nest.version, 1)));
            org.assertj.core.api.Assertions.assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        }
    }

    @Test
    void twoParallelAddItemsCannotExceedTheComponentLimit() throws Exception {
        long bundle = bundle(tenantA, product(tenantA, "ROOT"));
        for (int i = 0; i < 99; i++) {
            addItem(tenantA, bundle, product(tenantA, "C" + i).getId()).andExpect(status().isOk());
        }
        long p1 = product(tenantA, "P1").getId();
        long p2 = product(tenantA, "P2").getId();

        List<Integer> statuses = parallel(() -> addItem(tenantA, bundle, p1), () -> addItem(tenantA, bundle, p2));
        org.assertj.core.api.Assertions.assertThat(statuses).containsExactlyInAnyOrder(200, 400);
    }

    @Test
    void twoParallelComposesCannotJointlyExceedTheDepthLimit() throws Exception {
        Nest nest = nest();
        compose(tenantA, nest.l1, component("L2", nest.version, 1)).andExpect(status().isOk());
        compose(tenantA, nest.l4, component("LEAF", nest.version, 1)).andExpect(status().isOk());
        // l2 -> l3 and l3 -> l4 each fit alone (3 levels) but together make four.
        List<Integer> statuses = parallel(
                () -> compose(tenantA, nest.l2, component("L3", nest.version, 1)),
                () -> compose(tenantA, nest.l3, component("L4", nest.version, 1)));
        org.assertj.core.api.Assertions.assertThat(statuses).containsExactlyInAnyOrder(200, 400);
    }

    private interface Call {
        ResultActions run() throws Exception;
    }

    private List<Integer> parallel(Call first, Call second) throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<Integer>> futures = new ArrayList<>();
            for (Call call : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return call.run().andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (java.util.concurrent.Future<Integer> future : futures) {
                statuses.add(future.get(60, java.util.concurrent.TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private void link(long bundleId, long productId) {
        items.saveAndFlush(BundleItem.builder().bundle(bundles.findById(bundleId).orElseThrow())
                .productId(productId).quantity(1).sortOrder(0).build());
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

    private record Fan(long top, List<Long> mids, String version) {
        String[] leafComponents(int count) {
            return IntStream.range(0, count).mapToObj(i -> component("LEAF" + i, version, 1))
                    .toArray(String[]::new);
        }

        String[] midComponents() {
            return IntStream.range(0, mids.size()).mapToObj(i -> component("MIDX" + i, version, 1))
                    .toArray(String[]::new);
        }
    }

    private Fan fan(String tenantId, int leaves, int middles) throws Exception {
        long top = bundle(tenantId, product(tenantId, "TOP"));
        for (int i = 0; i < leaves; i++) {
            product(tenantId, "LEAF" + i);
        }
        List<Long> mids = new ArrayList<>();
        for (int i = 0; i < middles; i++) {
            mids.add(bundle(tenantId, product(tenantId, "MIDX" + i)));
        }
        return new Fan(top, mids, publish(tenantId));
    }

    private long productId(String tenantId, String sku) {
        return products.findAll().stream()
                .filter(p -> tenantId.equals(p.getTenantId()) && sku.equals(p.getSku()))
                .findFirst().orElseThrow().getId();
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
        String body = createRaw(tenantId, parent.getId())
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.data.id")).longValue();
    }

    private ResultActions createRaw(String tenantId, long productId) throws Exception {
        return send(tenantId, post("/api/v1/product-bundles"),
                "{\"productId\":" + productId + ",\"name\":\"bundle " + productId + "\"}");
    }

    private ResultActions addItem(String tenantId, long bundle, long productId) throws Exception {
        return send(tenantId, post("/api/v1/product-bundles/" + bundle + "/items"),
                "{\"productId\":" + productId + ",\"quantity\":1,\"optional\":false,\"sortOrder\":0}");
    }

    private String publish(String tenantId) throws Exception {
        String body = send(tenantId, post("/api/v1/catalog/publish"), "")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data.versionId");
    }

    private static String component(String sku, String version, int quantity) {
        return ("{\"sku\":\"%s\",\"catalogVersionId\":\"%s\",\"required\":true,"
                + "\"minQuantity\":1,\"maxQuantity\":%d,\"quantity\":%d}").formatted(sku, version, quantity, quantity);
    }

    private ResultActions compose(String tenantId, long bundle, String... components) throws Exception {
        return send(tenantId, put("/api/v1/product-bundles/" + bundle + "/structure"),
                "{\"components\":[" + String.join(",", components) + "]}");
    }

    private static void refused(ResultActions result, String code) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value(code));
    }

    private ResultActions resolve(String tenantId, long bundle) throws Exception {
        return mvc.perform(get("/api/v1/product-bundles/" + bundle + "/resolve")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("reader", "CPQ.User").tenantId(tenantId).bearer()));
    }

    private ResultActions send(String tenantId, MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenantId(tenantId).bearer()));
    }
}
