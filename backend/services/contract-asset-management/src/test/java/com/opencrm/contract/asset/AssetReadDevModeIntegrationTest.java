package com.opencrm.contract.asset;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.repository.SubscriptionRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.profiles.active=dev", "server.address=127.0.0.1",
                "spring.kafka.listener.auto-startup=false", "opencrm.erp-sync.enabled=false",
                "opencrm.subscription-ramp.enabled=false", "opencrm.outbox.relay.enabled=false"})
class AssetReadDevModeIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "?currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void anonymousBrowserCanReadOnlyTheLocalTenant(@LocalServerPort int port,
            @Autowired TransactionTemplate transactions, @Autowired SubscriptionRepository subscriptions,
            @Autowired AssetRepository assets, @Autowired AssetHistoryProjection history) throws Exception {
        var world = new AssetReadTenantFixture();
        transactions.executeWithoutResult(status -> world.seed(subscriptions, assets, history));
        String url = "http://127.0.0.1:" + port + "/api/v1/assets";
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create(url + "?tenantId=" + AssetReadTenantFixture.TID_B))
                    .header("X-Tenant-Id", AssetReadTenantFixture.TID_B.toString())
                    .timeout(Duration.ofSeconds(10)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains(AssetReadTenantFixture.PREDECESSOR, AssetReadTenantFixture.SUCCESSOR)
                    .doesNotContain(AssetReadTenantFixture.OTHER_TENANT, AssetReadTenantFixture.NULL_TENANT);

            Long hiddenId = world.assetIds.get(AssetReadTenantFixture.OTHER_TENANT);
            var hidden = HttpRequest.newBuilder(URI.create(url + "/" + hiddenId)).timeout(Duration.ofSeconds(10)).build();
            assertThat(client.send(hidden, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(404);
        }
    }
}
