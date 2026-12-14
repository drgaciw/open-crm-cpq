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
 * DRG-970: tenant scoping by id on the product, option-group and configuration-rule routes, against the real schema,
 * services and security chain. Every test works in its own tenants. Calls from another tenant carry the Admin role,
 * so a refusal is never a 403. A refusal must be a 404 with nothing written and nothing published.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ProductTenantScopeIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class ProductTenantScopeIntegrationTest {

    private static final String PRODUCTS = "/api/v1/products";
    private static final String OPTIONS = "/api/v1/product-options";
    private static final String RULES = "/api/v1/configuration";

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
    @ComponentScan(basePackages = {"com.opencrm.product.catalog", "com.opencrm.product.option",
            "com.opencrm.product.configrule", "com.opencrm.product.config", "com.opencrm.product.security"},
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
    @Autowired
    private CacheManager caches;

    private MockMvc mvc;
    private String tenantA;
    private String tenantB;
    private Product productA;
    private Product targetA;
    private long groupA;
    private long ruleA;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        caches.getCacheNames().forEach(name -> caches.getCache(name).clear());
        tenantA = "tenant-a-" + UUID.randomUUID();
        tenantB = "tenant-b-" + UUID.randomUUID();
        productA = product(tenantA, "P-" + UUID.randomUUID(), ProductStatus.DRAFT);
        targetA = product(tenantA, "T-" + UUID.randomUUID(), ProductStatus.ACTIVE);
        groupA = group(tenantA, productA);
        ruleA = rule(tenantA, productA, targetA);
    }

    // ----- products -----

    @Test
    void anotherTenantCannotGetTheProduct() throws Exception {
        send(tenantB, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isNotFound());
        send(tenantA, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isOk());
    }

    @Test
    void aCachedProductIsNotServedToAnotherTenant() throws Exception {
        send(tenantA, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isOk());
        send(tenantA, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isOk());

        send(tenantB, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isNotFound());
    }

    @Test
    void anotherTenantCannotUpdateTheProduct() throws Exception {
        refused(tenantB, put(PRODUCTS + "/" + productA.getId()), "{\"name\":\"renamed\"}");
    }

    @Test
    void anotherTenantCannotActivateTheProduct() throws Exception {
        refused(tenantB, post(PRODUCTS + "/" + productA.getId() + "/activate"), "");
    }

    @Test
    void anotherTenantCannotDeprecateTheProduct() throws Exception {
        refused(tenantB, post(PRODUCTS + "/" + targetA.getId() + "/deprecate"), "");
    }

    @Test
    void anotherTenantCannotRetireTheProduct() throws Exception {
        refused(tenantB, post(PRODUCTS + "/" + targetA.getId() + "/retire?reason=gone"), "");
    }

    @Test
    void anotherTenantCannotDeleteTheProduct() throws Exception {
        refused(tenantB, delete(PRODUCTS + "/" + productA.getId()), "");
    }

    @Test
    void aUserWithoutATenantIsRefusedOnProductAndRuleReads() throws Exception {
        Product untenanted = product(null, "U-" + UUID.randomUUID(), ProductStatus.DRAFT);

        for (String tid : new String[]{" ", ""}) {
            sendAsUserWithTid(tid, get(PRODUCTS + "/" + untenanted.getId())).andExpect(status().isForbidden());
            sendAsUserWithTid(tid, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isForbidden());
            sendAsUserWithTid(tid, get(RULES + "/rules/product/" + untenanted.getId()))
                    .andExpect(status().isForbidden());
            sendAsUserWithTid(tid, get(RULES + "/rules?size=10")).andExpect(status().isForbidden());
        }
    }

    @Test
    void aTenantedUserStillGetsNotFoundForAForeignProduct() throws Exception {
        send(tenantB, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isNotFound());
    }

    @Test
    void aServiceTokenStillReadsTheRulesOfAProductWithoutATenant() throws Exception {
        Product untenanted = product(null, "U-" + UUID.randomUUID(), ProductStatus.DRAFT);

        send(null, get(RULES + "/rules/product/" + untenanted.getId())).andExpect(status().isOk());
        send(null, get(RULES + "/rules/product/" + productA.getId())).andExpect(status().isNotFound());
    }

    @Test
    void aCallerWithoutATenantSeesOnlyProductsWithoutATenant() throws Exception {
        Product untenanted = product(null, "U-" + UUID.randomUUID(), ProductStatus.DRAFT);

        send(null, get(PRODUCTS + "/" + untenanted.getId())).andExpect(status().isOk());
        send(null, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isNotFound());
        send(tenantA, get(PRODUCTS + "/" + untenanted.getId())).andExpect(status().isNotFound());
    }

    @Test
    void theOwningTenantKeepsEveryProductWrite() throws Exception {
        send(tenantA, put(PRODUCTS + "/" + productA.getId()), "{\"name\":\"renamed\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("renamed"));
        send(tenantA, post(PRODUCTS + "/" + productA.getId() + "/activate"), "").andExpect(status().isOk());
        send(tenantA, post(PRODUCTS + "/" + productA.getId() + "/deprecate"), "").andExpect(status().isOk());
        send(tenantA, post(PRODUCTS + "/" + targetA.getId() + "/retire?reason=gone"), "")
                .andExpect(status().isOk());
        send(tenantA, delete(PRODUCTS + "/" + productA.getId()), "").andExpect(status().isNoContent());
        send(tenantA, get(PRODUCTS + "/" + productA.getId())).andExpect(status().isNotFound());
    }

    // ----- option groups -----

    @Test
    void anotherTenantCannotReadAnOptionGroup() throws Exception {
        send(tenantB, get(OPTIONS + "/groups/" + groupA)).andExpect(status().isNotFound());
        send(tenantB, get(OPTIONS + "/groups/product/" + productA.getId())).andExpect(status().isNotFound());
        send(tenantA, get(OPTIONS + "/groups/" + groupA)).andExpect(status().isOk());
        send(tenantA, get(OPTIONS + "/groups/product/" + productA.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(groupA));
    }

    @Test
    void anotherTenantCannotCreateAnOptionGroupOnTheProduct() throws Exception {
        refused(tenantB, post(OPTIONS + "/groups"), groupBody(productA));
    }

    @Test
    void anotherTenantCannotAddAnOption() throws Exception {
        refused(tenantB, post(OPTIONS + "/groups/" + groupA + "/options"), optionBody(targetA));
    }

    @Test
    void anOptionCannotReferenceAnotherTenantsProduct() throws Exception {
        long groupB = group(tenantB, product(tenantB, "B-" + UUID.randomUUID(), ProductStatus.DRAFT));

        refused(tenantB, post(OPTIONS + "/groups/" + groupB + "/options"),
                optionBody(productA));
    }

    @Test
    void anotherTenantCannotDeleteAnOptionGroup() throws Exception {
        refused(tenantB, delete(OPTIONS + "/groups/" + groupA), "");
    }

    @Test
    void theOwningTenantKeepsEveryOptionWrite() throws Exception {
        send(tenantA, post(OPTIONS + "/groups/" + groupA + "/options"), optionBody(targetA))
                .andExpect(status().is2xxSuccessful());
        send(tenantA, delete(OPTIONS + "/groups/" + groupA), "").andExpect(status().isNoContent());
        send(tenantA, get(OPTIONS + "/groups/" + groupA)).andExpect(status().isNotFound());
    }

    // ----- configuration rules -----

    @Test
    void anotherTenantCannotReadARule() throws Exception {
        send(tenantB, get(RULES + "/rules/" + ruleA)).andExpect(status().isNotFound());
        send(tenantB, get(RULES + "/rules/product/" + productA.getId())).andExpect(status().isNotFound());
        send(tenantA, get(RULES + "/rules/" + ruleA)).andExpect(status().isOk());
        send(tenantA, get(RULES + "/rules/product/" + productA.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(ruleA));
    }

    @Test
    void listReturnsOnlyTheCallersTenantRules() throws Exception {
        Product sourceB = product(tenantB, "B-" + UUID.randomUUID(), ProductStatus.ACTIVE);
        long ruleB = rule(tenantB, sourceB, null);

        assertThat(listedRuleIds(tenantA)).containsExactly(ruleA);
        assertThat(listedRuleIds(tenantB)).containsExactly(ruleB);
    }

    @Test
    void anotherTenantCannotCreateARuleOnTheirSourceOrTarget() throws Exception {
        Product sourceB = product(tenantB, "B-" + UUID.randomUUID(), ProductStatus.ACTIVE);

        refused(tenantB, post(RULES + "/rules"), ruleBody(productA, null));
        refused(tenantB, post(RULES + "/rules"), ruleBody(sourceB, productA));
    }

    @Test
    void anotherTenantCannotUpdateOrDeleteTheRule() throws Exception {
        refused(tenantB, put(RULES + "/rules/" + ruleA), updateBody(null));
        refused(tenantB, delete(RULES + "/rules/" + ruleA), "");
    }

    @Test
    void aRuleCannotBeRetargetedToAnotherTenantsProduct() throws Exception {
        Product foreign = product(tenantB, "B-" + UUID.randomUUID(), ProductStatus.ACTIVE);

        refused(tenantA, put(RULES + "/rules/" + ruleA), updateBody(foreign));
    }

    @Test
    void validateRefusesAnotherTenantsProducts() throws Exception {
        refused(tenantB, post(RULES + "/validate"), "[" + productA.getId() + "]");
        send(tenantA, post(RULES + "/validate"), "[" + productA.getId() + "]").andExpect(status().isOk());
    }

    @Test
    void theOwningTenantKeepsEveryRuleWrite() throws Exception {
        send(tenantA, post(RULES + "/rules"), ruleBody(targetA, productA)).andExpect(status().isCreated());
        send(tenantA, put(RULES + "/rules/" + ruleA), updateBody(productA)).andExpect(status().isOk());
        send(tenantA, delete(RULES + "/rules/" + ruleA), "").andExpect(status().isNoContent());
        send(tenantA, get(RULES + "/rules/" + ruleA)).andExpect(status().isNotFound());
    }

    // ----- helpers -----

    private void refused(String tenantId, MockHttpServletRequestBuilder request, String body) throws Exception {
        List<String> before = stored();

        send(tenantId, request, body).andExpect(status().isNotFound());

        assertThat(stored()).isEqualTo(before);
    }

    /** Every product, option group, option, rule and outbox row, so any write or publish shows up. */
    private List<String> stored() {
        return jdbc.queryForList("""
                SELECT row_to_json(p)::text FROM product.products p
                UNION ALL SELECT row_to_json(g)::text FROM product.product_option_groups g
                UNION ALL SELECT row_to_json(o)::text FROM product.product_options o
                UNION ALL SELECT row_to_json(r)::text FROM product.configuration_rules r
                UNION ALL SELECT row_to_json(e)::text FROM product.outbox_events e
                ORDER BY 1
                """, String.class);
    }

    private Product product(String tenantId, String sku, ProductStatus status) {
        return products.saveAndFlush(Product.builder()
                .sku(sku)
                .name(sku + " name")
                .productType(ProductType.CUSTOM)
                .category(ProductCategory.SUBSCRIPTION)
                .status(status)
                .tenantId(tenantId)
                .build());
    }

    private long group(String tenantId, Product owner) throws Exception {
        String body = send(tenantId, post(OPTIONS + "/groups"), groupBody(owner))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.data.id")).longValue();
    }

    private static String groupBody(Product owner) {
        return "{\"productId\":" + owner.getId() + ",\"name\":\"group\",\"selectionType\":\"SINGLE\","
                + "\"minSelections\":0,\"maxSelections\":1}";
    }

    private static String optionBody(Product component) {
        return "{\"name\":\"opt\",\"defaultOption\":false,\"sortOrder\":0,\"productId\":" + component.getId() + "}";
    }

    private long rule(String tenantId, Product source, Product target) throws Exception {
        String body = send(tenantId, post(RULES + "/rules"), ruleBody(source, target))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.data.id")).longValue();
    }

    private static String ruleBody(Product source, Product target) {
        return "{\"name\":\"rule\",\"ruleType\":\"REQUIRES\",\"sourceProductId\":" + source.getId()
                + (target == null ? "" : ",\"targetProductId\":" + target.getId()) + ",\"priority\":1}";
    }

    private static String updateBody(Product target) {
        return "{\"name\":\"renamed\",\"ruleType\":\"REQUIRES\","
                + (target == null ? "" : "\"targetProductId\":" + target.getId() + ",")
                + "\"priority\":2,\"status\":\"ACTIVE\"}";
    }

    private List<Long> listedRuleIds(String tenantId) throws Exception {
        String body = send(tenantId, get(RULES + "/rules?size=200"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(body, "$.data.content[*].id");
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

    private ResultActions sendAsUserWithTid(String tid, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION,
                TestTokens.user("alice", "Admin").tenantId(tid).bearer()));
    }
}
