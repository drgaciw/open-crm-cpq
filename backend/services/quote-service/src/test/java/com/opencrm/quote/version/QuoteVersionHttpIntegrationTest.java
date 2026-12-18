package com.opencrm.quote.version;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.filter.OncePerRequestFilter;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * DRG-450 / BC-05-04 against real PostgreSQL and HTTP: V1_27 matches the entity, the four routes resolve, a frozen
 * version cannot be changed in the database, and two revisions of the same quote version cannot both win.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = QuoteVersionHttpIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.profiles.active=test", "opencrm.security.mode=dev", "opencrm.kafka.inbox.enabled=false",
                "opencrm.outbox.relay.enabled=false", "spring.kafka.listener.auto-startup=false",
                "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.properties.hibernate.default_schema=quote",
                "spring.flyway.enabled=true", "spring.flyway.schemas=quote", "spring.flyway.default-schema=quote",
                "spring.datasource.hikari.maximum-pool-size=5",
                "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"})
class QuoteVersionHttpIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024).withMemorySwap(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        props.add("spring.datasource.username", POSTGRES::getUsername);
        props.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = "com.opencrm.quote")
    @EnableJpaRepositories(basePackages = {"com.opencrm.quote.quote", "com.opencrm.quote.lineitem",
            "com.opencrm.quote.version"})
    @Import({QuoteVersionController.class, QuoteVersionService.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        OutboxEventPublisher outbox() {
            return mock(OutboxEventPublisher.class);
        }

        /** Signs the request in with a user token when {@code X-Test-Tid} is sent; an empty value means no tid. */
        @Bean
        @Order(Ordered.LOWEST_PRECEDENCE)
        OncePerRequestFilter testTokenFilter() {
            return new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                        FilterChain chain) throws IOException, ServletException {
                    String tid = request.getHeader("X-Test-Tid");
                    if (tid == null) {
                        chain.doFilter(request, response);
                        return;
                    }
                    Jwt.Builder jwt = Jwt.withTokenValue("synthetic").header("alg", "none").subject("user")
                            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300));
                    if (!tid.equals("none")) {
                        jwt.claim("tid", tid);
                    }
                    var previous = SecurityContextHolder.getContext();
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new JwtAuthenticationToken(jwt.build(), List.of()));
                    SecurityContextHolder.setContext(context);
                    try {
                        chain.doFilter(request, response);
                    } finally {
                        SecurityContextHolder.setContext(previous);
                    }
                }
            };
        }
    }

    @Autowired QuoteRepository quotes;
    @Autowired QuoteLineItemRepository lines;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    @DisplayName("revise, GetVersion and CompareVersions over HTTP; working changes leave the frozen quantity and total "
            + "alone, and the frozen row refuses UPDATE and DELETE")
    void reviseReadCompareAndRefuseChanges() throws Exception {
        Quote quote = savedQuote();
        QuoteLineItem line = lines.saveAndFlush(QuoteLineItem.builder().quote(quote).lineNumber(1)
                .productExternalId("PROD-1").quantity(2).listPrice(new BigDecimal("10.00")).build());
        jdbc.update("UPDATE quote.quotes SET total_amount = 20.00 WHERE id = ?", quote.getId());

        HttpResponse<String> revised = revise(quote.getId(), quote.getVersion());
        assertThat(revised.statusCode()).isEqualTo(201);
        assertThat(data(revised).get("revisedVersionNumber").asInt()).isEqualTo(1);
        assertThat(data(revised).get("currentVersionNumber").asInt()).isEqualTo(2);
        assertThat(data(revised).get("quoteVersion").asLong()).isGreaterThan(quote.getVersion());

        jdbc.update("UPDATE quote.quote_line_items SET quantity = 7 WHERE id = ?", line.getId());
        jdbc.update("UPDATE quote.quotes SET total_amount = 70.00 WHERE id = ?", quote.getId());

        JsonNode frozen = data(get(quote.getId(), "/versions/1"));
        assertThat(frozen.get("current").asBoolean()).isFalse();
        assertThat(frozen.get("snapshot").get("lines").get(0).get("quantity").asInt()).isEqualTo(2);
        assertThat(frozen.get("snapshot").get("totalAmount").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(frozen.get("snapshot").get("startDate").asText()).isEqualTo("2027-01-01");
        assertThat(frozen.get("snapshot").get("validUntil").asText()).isEqualTo("2027-01-31");

        JsonNode working = data(get(quote.getId(), "/versions/2"));
        assertThat(working.get("current").asBoolean()).isTrue();
        assertThat(working.get("snapshot").get("lines").get(0).get("quantity").asInt()).isEqualTo(7);
        assertThat(working.get("snapshot").get("totalAmount").decimalValue()).isEqualByComparingTo("70.00");
        assertThat(data(get(quote.getId(), "/versions"))).hasSize(2);

        JsonNode diff = data(get(quote.getId(), "/versions/compare?from=1&to=2"));
        assertThat(diff.get("headerChanges")).anySatisfy(change -> {
            assertThat(change.get("field").asText()).isEqualTo("totalAmount");
            assertThat(change.get("before").decimalValue()).isEqualByComparingTo("20.00");
            assertThat(change.get("after").decimalValue()).isEqualByComparingTo("70.00");
        });
        assertThat(diff.get("lines")).hasSize(1);
        assertThat(diff.get("lines").get(0).get("change").asText()).isEqualTo("CHANGED");
        assertThat(diff.get("lines").get(0).get("changes").get(0).get("field").asText()).isEqualTo("quantity");

        assertThatThrownBy(() -> jdbc.update("UPDATE quote.quote_versions SET snapshot_json = '{}' WHERE quote_id = ?",
                quote.getId())).isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM quote.quote_versions WHERE quote_id = ?", quote.getId()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
    }

    @Test
    @DisplayName("concurrent revisions of one quote version: one wins, the rest get 409")
    void concurrentRevisionsDoNotBothWin() throws Exception {
        Quote quote = savedQuote();

        List<Integer> statuses;
        try (var pool = Executors.newFixedThreadPool(3)) {
            List<Future<Integer>> calls = pool.invokeAll(IntStream.range(0, 3)
                    .<java.util.concurrent.Callable<Integer>>mapToObj(
                            _ -> () -> revise(quote.getId(), quote.getVersion()).statusCode())
                    .toList());
            statuses = new java.util.ArrayList<>();
            for (Future<Integer> call : calls) {
                statuses.add(call.get());
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(201, 409, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quote.quote_versions WHERE quote_id = ?", Integer.class,
                quote.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("over HTTP, another tenant gets 404 and a token without tid gets 403 on all four routes")
    void otherTenantAndTenantlessTokenAreRefused() throws Exception {
        Quote quote = savedQuote();

        for (var expected : java.util.Map.of("tenant-b", 404, "none", 403, "tenant-a", 200).entrySet()) {
            for (String path : List.of("/versions", "/versions/1", "/versions/compare?from=1&to=1")) {
                assertThat(status(HttpRequest.newBuilder(uri(quote.getId(), path)).GET(), expected.getKey()))
                        .as(expected.getKey() + " " + path).isEqualTo(expected.getValue());
            }
        }
        for (var refused : java.util.Map.of("tenant-b", 404, "none", 403).entrySet()) {
            assertThat(status(reviseRequest(quote.getId(), quote.getVersion()), refused.getKey()))
                    .isEqualTo(refused.getValue());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quote.quote_versions WHERE quote_id = ?", Integer.class,
                quote.getId())).isZero();
        assertThat(status(reviseRequest(quote.getId(), quote.getVersion()), "tenant-a")).isEqualTo(201);
    }

    private int status(HttpRequest.Builder request, String tid) throws IOException, InterruptedException {
        return http.send(request.header("X-Test-Tid", tid).build(), HttpResponse.BodyHandlers.ofString())
                .statusCode();
    }

    private HttpRequest.Builder reviseRequest(Long quoteId, Long expectedVersion) {
        return HttpRequest.newBuilder(uri(quoteId, "/revise"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"expectedQuoteVersion\":" + expectedVersion + "}"));
    }

    private Quote savedQuote() {
        return quotes.saveAndFlush(Quote.builder().quoteNumber("Q-" + UUID.randomUUID()).name("DRG-450 synthetic")
                .tenantId("tenant-a").customerExternalId("synthetic-customer").status(QuoteStatus.APPROVED)
                .startDate(LocalDate.of(2027, 1, 1)).validUntil(LocalDate.of(2027, 1, 31)).build());
    }

    private HttpResponse<String> revise(Long quoteId, Long expectedVersion) throws IOException, InterruptedException {
        return http.send(reviseRequest(quoteId, expectedVersion).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(Long quoteId, String path) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri(quoteId, path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response;
    }

    private JsonNode data(HttpResponse<String> response) throws IOException {
        return mapper.readTree(response.body()).get("data");
    }

    private URI uri(Long quoteId, String path) {
        return URI.create("http://localhost:" + port + "/api/v1/quotes/" + quoteId + path);
    }
}
