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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-423 / BC-01-06: tenant scoping of the catalog serving reads against the real schema, security chain and
 * service (no stubbed repository). Tenant B must get 404, never 304, and no ETag for tenant A's rows.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = CatalogServingApiTenantIntegrationTest.App.class, properties = {
        "spring.profiles.active=test",
        "spring.cache.type=simple",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.outbox.relay.enabled=false"
})
class CatalogServingApiTenantIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    /**
     * Not {@code ProductServiceApplication}: it scans {@code com.opencrm.security}, which on the test classpath also
     * picks up a security test-jar application that excludes JPA.
     */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableJpaAuditing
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

    @Test
    void ownerGetsCachingHeadersAndAnotherTenantGetsNotFoundWithoutEtag() throws Exception {
        Product seat = product(tenantA, "SEAT");
        String versionA = publish(tenantA);
        // Tenant B has its own published version, so a miss is not just "no data".
        product(tenantB, "SEAT");
        String versionB = publish(tenantB);

        String productPath = "/api/v1/catalog/versions/" + versionA + "/products/" + seat.getId();
        String productEtag = read(tenantA, productPath, null).andExpect(status().isOk())
                .andExpect(header().string("X-Catalog-Version", versionA))
                .andExpect(jsonPath("$.data.sku").value("SEAT"))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        String listPath = "/api/v1/catalog/versions/" + versionA + "/products";
        String listEtag = read(tenantA, listPath, null).andExpect(status().isOk())
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        String versionPath = "/api/v1/catalog/versions/" + versionA;
        String versionEtag = read(tenantA, versionPath, null).andExpect(status().isOk())
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        read(tenantA, productPath, productEtag).andExpect(status().isNotModified());

        // Tenant B: A's version id and product, with A's ETags presented, and with "*".
        for (String[] probe : new String[][] {{productPath, productEtag}, {listPath, listEtag},
                {versionPath, versionEtag}, {productPath, "*"}, {listPath, "*"}, {versionPath, "*"}}) {
            var response = read(tenantB, probe[0], probe[1]).andExpect(status().isNotFound()).andReturn().getResponse();
            assertThat(response.getHeader(HttpHeaders.ETAG)).isNull();
            assertThat(response.getHeader("X-Catalog-Version")).isNull();
        }
        // B's own version does not contain A's product id.
        read(tenantB, "/api/v1/catalog/versions/" + versionB + "/products/" + seat.getId(), null)
                .andExpect(status().isNotFound());
    }

    @Test
    void latestReadsAreScopedToTheCallersTenant() throws Exception {
        product(tenantA, "SEAT");
        String versionA = publish(tenantA);

        read(tenantA, "/api/v1/catalog/versions/latest/products", null).andExpect(status().isOk())
                .andExpect(header().string("X-Catalog-Version", versionA))
                .andExpect(jsonPath("$.data[0].sku").value("SEAT"));
        // Tenant B has published nothing: it must not fall back to A's latest version.
        for (String path : List.of("/api/v1/catalog/versions/latest", "/api/v1/catalog/versions/latest/products")) {
            var response = read(tenantB, path, "*").andExpect(status().isNotFound()).andReturn().getResponse();
            assertThat(response.getHeader(HttpHeaders.ETAG)).isNull();
        }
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

    private ResultActions read(String tenantId, String path, String ifNoneMatch) throws Exception {
        var request = get(path).header(HttpHeaders.AUTHORIZATION,
                TestTokens.user("reader", "CPQ.User").tenantId(tenantId).bearer());
        if (ifNoneMatch != null) {
            request = request.header(HttpHeaders.IF_NONE_MATCH, ifNoneMatch);
        }
        return mvc.perform(request);
    }
}
