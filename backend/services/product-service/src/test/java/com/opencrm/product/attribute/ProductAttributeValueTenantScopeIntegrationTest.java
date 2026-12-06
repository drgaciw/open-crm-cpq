package com.opencrm.product.attribute;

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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-969: tenant scoping on the product attribute value routes, against the real schema and security chain.
 * Calls from another tenant carry the Admin role, so a refusal is never a 403.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ProductAttributeValueTenantScopeIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class ProductAttributeValueTenantScopeIntegrationTest {

    private static final String BASE = "/api/v1/product-attributes";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @EnableJpaRepositories(basePackages = {"com.opencrm.product", "com.opencrm.common"})
    @ComponentScan(basePackages = {"com.opencrm.product.attribute", "com.opencrm.product.catalog",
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
    private ProductAttributeRepository attributes;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;
    private String tenantA;
    private String tenantB;
    private Product productA;
    private long attributeId;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        tenantA = "tenant-a-" + UUID.randomUUID();
        tenantB = "tenant-b-" + UUID.randomUUID();
        productA = product(tenantA, "A-" + UUID.randomUUID());
        attributeId = attribute("color-" + UUID.randomUUID());
        send(tenantA, post(valuesPath(productA)), setBody("red")).andExpect(status().isOk());
    }

    @Test
    void anotherTenantCannotReadTheValues() throws Exception {
        send(tenantB, get(valuesPath(productA))).andExpect(status().isNotFound());
        send(tenantA, get(valuesPath(productA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].value").value("red"));
    }

    @Test
    void anotherTenantCannotWriteAValue() throws Exception {
        send(tenantB, post(valuesPath(productA)), setBody("blue")).andExpect(status().isNotFound());
        assertThat(storedValues(productA)).containsExactly("red");
    }

    @Test
    void anotherTenantCannotAddAValueForAnotherAttribute() throws Exception {
        long second = attribute("size-" + UUID.randomUUID());
        send(tenantB, post(valuesPath(productA)), "{\"attributeId\":" + second + ",\"value\":\"L\"}")
                .andExpect(status().isNotFound());
        assertThat(storedValues(productA)).containsExactly("red");
    }

    @Test
    void anUnknownProductReadsAsNotFound() throws Exception {
        send(tenantA, get(BASE + "/products/" + Long.MAX_VALUE + "/values")).andExpect(status().isNotFound());
    }

    @Test
    void productsWithoutATenantMatchOnlyCallersWithoutOne() throws Exception {
        Product untenanted = product(null, "N-" + UUID.randomUUID());
        send(null, post(valuesPath(untenanted)), setBody("green")).andExpect(status().isOk());
        send(null, get(valuesPath(untenanted))).andExpect(status().isOk());
        send(tenantA, get(valuesPath(untenanted))).andExpect(status().isNotFound());
        send(tenantA, post(valuesPath(untenanted)), setBody("x")).andExpect(status().isNotFound());
        send(null, get(valuesPath(productA))).andExpect(status().isNotFound());
        send(null, post(valuesPath(productA)), setBody("x")).andExpect(status().isNotFound());
        assertThat(storedValues(productA)).containsExactly("red");
        assertThat(storedValues(untenanted)).containsExactly("green");
    }

    @Test
    void theOwningTenantCanStillWrite() throws Exception {
        send(tenantA, post(valuesPath(productA)), setBody("blue")).andExpect(status().isOk());
        assertThat(storedValues(productA)).containsExactly("blue");
    }

    @Test
    void aDeletedProductReadsAsNotFoundToItsOwnTenant() throws Exception {
        jdbc.update("UPDATE product.products SET is_deleted = TRUE WHERE id = ?", productA.getId());
        send(tenantA, get(valuesPath(productA))).andExpect(status().isNotFound());
        send(tenantA, post(valuesPath(productA)), setBody("blue")).andExpect(status().isNotFound());
        assertThat(storedValues(productA)).containsExactly("red");
    }

    @Test
    void aServiceTokenWithoutATenantCannotReachATenantProduct() throws Exception {
        String bearer = TestTokens.service("quote-service", "Admin").bearer();
        mvc.perform(get(valuesPath(productA)).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().is4xxClientError());
        mvc.perform(post(valuesPath(productA)).contentType(MediaType.APPLICATION_JSON).content(setBody("blue"))
                .header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().is4xxClientError());
        assertThat(storedValues(productA)).containsExactly("red");
    }

    private List<String> storedValues(Product product) {
        return jdbc.queryForList(
                "SELECT value FROM product.product_attribute_values WHERE product_id = ? AND NOT is_deleted ORDER BY id",
                String.class, product.getId());
    }

    private String valuesPath(Product product) {
        return BASE + "/products/" + product.getId() + "/values";
    }

    private String setBody(String value) {
        return "{\"attributeId\":" + attributeId + ",\"value\":\"" + value + "\"}";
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

    private long attribute(String name) {
        return attributes.saveAndFlush(ProductAttribute.builder()
                .name(name)
                .dataType(AttributeDataType.STRING)
                .build()).getId();
    }

    private ResultActions send(String tenantId, MockHttpServletRequestBuilder request) throws Exception {
        return send(tenantId, request, "");
    }

    /** A null tenant is sent as a blank {@code tid}, which ProductTenantResolver reads as no tenant. */
    private ResultActions send(String tenantId, MockHttpServletRequestBuilder request, String body) throws Exception {
        String tid = tenantId == null ? " " : tenantId;
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenantId(tid).bearer()));
    }
}
