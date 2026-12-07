package com.opencrm.contract.asset;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.repository.SubscriptionRepository;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@Testcontainers
@Transactional
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=dev",
        "opencrm.env=local",
        "server.address=127.0.0.1",
        "opencrm.security.local-development.enabled=true",
        "opencrm.security.local-development.tenant-id=aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"})
class AssetReadLocalDevelopmentIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = POSTGRES.getJdbcUrl();
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=contract";
        });
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired WebApplicationContext context;
    @Autowired SubscriptionRepository subscriptions;
    @Autowired AssetRepository assets;
    @Autowired AssetHistoryProjection history;

    private AssetReadTenantFixture world;
    private MockMvc mvc;

    @BeforeEach
    void seed() {
        world = new AssetReadTenantFixture();
        world.seed(subscriptions, assets, history);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anonymousAssetReadsAreLimitedToTheConfiguredTenant() throws Exception {
        String body = mvc.perform(get("/api/v1/assets")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains(AssetReadTenantFixture.PREDECESSOR)
                .doesNotContain(AssetReadTenantFixture.OTHER_TENANT, AssetReadTenantFixture.NULL_TENANT);
        mvc.perform(get("/api/v1/assets/{id}", world.assetIds.get(AssetReadTenantFixture.OTHER_TENANT)))
                .andExpect(status().isNotFound());
    }

    @Test
    void bearerRequestDoesNotAcquireTheLocalIdentity() throws Exception {
        mvc.perform(get("/api/v1/assets").header("Authorization", "Bearer service-token"))
                .andExpect(status().isForbidden());
    }
}
