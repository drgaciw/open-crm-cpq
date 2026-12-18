package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.BulkLineItemRemovalRequest;
import com.opencrm.quote.lineitem.GroupLinesRequest;
import com.opencrm.quote.lineitem.LineItemCreateRequest;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.lineitem.QuoteLineItemService;
import com.opencrm.quote.lineitem.QuoteTermExtensionAuditWriter;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@Tag("integration")
@Testcontainers
@SpringBootTest(classes = QuoteRouteIsolationIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.default_schema=quote", "spring.flyway.enabled=true",
        "spring.flyway.schemas=quote", "spring.flyway.default-schema=quote",
        "spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.minimum-idle=1",
        "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
})
@DisplayName("Quote tenant and account isolation on PostgreSQL (DRG-955)")
class QuoteRouteIsolationIntegrationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = "com.opencrm.quote")
    @EnableJpaRepositories(basePackages = {"com.opencrm.quote.quote", "com.opencrm.quote.lineitem"})
    static class App {
        @Bean QuotePoolPricing poolPricing() { return mock(QuotePoolPricing.class); }
        @Bean
        QuoteContinuationService continuationService() {
            return mock(QuoteContinuationService.class);
        }

        @Bean com.opencrm.quote.approval.QuotePolicyEvaluation policyEvaluation() {
            return _ -> new com.opencrm.quote.approval.QuotePolicyVerdict(true, "PASS", 1L, null);
        }

        @Bean
        QuoteService quoteService(QuoteRepository quotes, QuoteLineItemRepository lines) {
            return new QuoteService(quotes, Mappers.getMapper(QuoteMapper.class), mock(QuoteNumberGenerator.class),
                    mock(QuoteEventPublisher.class), lines, mock(PricingServiceClient.class),
                    mock(ProductServiceClient.class), new ObjectMapper(), mock(OutboxEventPublisher.class),
                    new CurrentActor("service:quote-service-it", false), mock(RampScheduleGuard.class));
        }

        @Bean
        QuoteLineItemService lineService(QuoteRepository quotes, QuoteLineItemRepository lines) {
            return new QuoteLineItemService(lines, quotes, mock(RampScheduleAttacher.class),
                    mock(RampScheduleGuard.class), mock(QuoteTermExtensionAuditWriter.class),
                    mock(OutboxEventPublisher.class));
        }
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired QuoteRepository quotes;
    @Autowired QuoteService service;
    @Autowired QuoteLineItemService lineService;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
        quotes.deleteAll();
    }

    @Test
    @DisplayName("reads, lists and changes stay inside the caller's tenant and account")
    void quotesFollowVisibility() {
        Quote own = save("Q-ISO-1", "tenant-a", "account-a");
        save("Q-ISO-2", "tenant-a", "account-b");
        save("Q-ISO-3", "tenant-b", "account-a");
        Quote untenanted = save("Q-ISO-4", null, "account-a");

        signIn("tenant-a", "account-a");
        assertThat(listed(null)).containsExactly("Q-ISO-1");
        assertThat(listed("account-b")).isEmpty();
        assertThat(service.getById(own.getId()).getQuoteNumber()).isEqualTo("Q-ISO-1");
        assertThat(service.getByQuoteNumber("Q-ISO-1").getId()).isEqualTo(own.getId());
        assertThat(lineService.getLineItems(own.getId())).isEmpty();
        assertNotVisible(untenanted);

        signIn("tenant-a", null);
        assertThat(listed(null)).containsExactly("Q-ISO-1", "Q-ISO-2");
        assertThat(service.list(PageRequest.of(0, 1), null, null, null).getTotalElements()).isEqualTo(2);

        signIn("tenant-b", null);
        assertThat(listed(null)).containsExactly("Q-ISO-3");
        assertNotVisible(own);

        signIn("tenant-a", "account-b");
        assertThat(listed(null)).containsExactly("Q-ISO-2");
        assertNotVisible(own);

        signIn(null, null);
        assertThatThrownBy(() -> listed(null)).isInstanceOfSatisfying(BusinessException.class,
                refused -> assertThat(refused.getErrorCode()).isEqualTo("TENANT_REQUIRED"));
        assertThatThrownBy(() -> service.getById(own.getId())).isInstanceOfSatisfying(BusinessException.class,
                refused -> assertThat(refused.getErrorCode()).isEqualTo("TENANT_REQUIRED"));

        SecurityContextHolder.clearContext();
        assertThat(listed(null)).containsExactly("Q-ISO-1", "Q-ISO-2", "Q-ISO-3", "Q-ISO-4");
        assertThat(service.getById(untenanted.getId()).getQuoteNumber()).isEqualTo("Q-ISO-4");
        assertThat(quotes.findByIdAndDeletedFalse(own.getId())).get()
                .extracting(quote -> quote.getStatus()).isEqualTo(QuoteStatus.DRAFT);

        signIn("tenant-a", "account-a");
        assertThat(service.cancel(own.getId()).getStatus()).isEqualTo(QuoteStatus.CANCELLED);
    }

    @Test
    @DisplayName("a sent quote is accepted only by a caller who can see it")
    void acceptFollowsVisibility() {
        long id = quotes.saveAndFlush(Quote.builder().quoteNumber("Q-ISO-ACC").name("Accept")
                .tenantId("tenant-a").customerExternalId("account-a").status(QuoteStatus.SENT)
                .durationInMonths(12).currency("USD").build()).getId();

        signIn("tenant-b", null);
        assertThatThrownBy(() -> service.accept(id)).isInstanceOf(ResourceNotFoundException.class);
        signIn("tenant-a", "account-b");
        assertThatThrownBy(() -> service.accept(id)).isInstanceOf(ResourceNotFoundException.class);
        signIn(null, null);
        assertThatThrownBy(() -> service.accept(id)).isInstanceOfSatisfying(BusinessException.class,
                refused -> assertThat(refused.getErrorCode()).isEqualTo("TENANT_REQUIRED"));

        assertThat(quotes.findByIdAndDeletedFalse(id)).get().satisfies(stored -> {
            assertThat(stored.getStatus()).isEqualTo(QuoteStatus.SENT);
            assertThat(stored.getAcceptedAt()).isNull();
        });
    }

    @Test
    @DisplayName("a service token cannot group or bulk-remove lines of a quote without a tenant")
    void serviceTokenAndQuoteWithoutTenant() {
        long id = save("Q-ISO-SVC", null, "account-a").getId();
        GroupLinesRequest group = new GroupLinesRequest(List.of(1L), "g", 0L);
        BulkLineItemRemovalRequest remove = new BulkLineItemRemovalRequest(List.of(1L), 0L);

        signInService("tenant-a");
        assertThatThrownBy(() -> lineService.groupLines(id, group)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> lineService.bulkRemoveLineItems(id, remove))
                .isInstanceOf(ResourceNotFoundException.class);

        signInService(null);
        assertThatThrownBy(() -> lineService.groupLines(id, group)).isInstanceOfSatisfying(BusinessException.class,
                refused -> assertThat(refused.getErrorCode()).isEqualTo("TENANT_REQUIRED"));
        assertThatThrownBy(() -> lineService.bulkRemoveLineItems(id, remove))
                .isInstanceOfSatisfying(BusinessException.class,
                        refused -> assertThat(refused.getErrorCode()).isEqualTo("TENANT_REQUIRED"));
    }

    private static void signInService(String tenantId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("service")
                .claim("azp", "client").claim("idtyp", "app")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (tenantId != null) {
            jwt.claim("tid", tenantId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority("ROLE_User"))));
    }

    private void assertNotVisible(Quote quote) {
        long id = quote.getId();
        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getByQuoteNumber(quote.getQuoteNumber()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> lineService.getLineItems(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.cancel(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.clone(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> lineService.addLineItem(id, new LineItemCreateRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> lineService.removeLineItem(id, 1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> lineService.groupLines(id, new GroupLinesRequest(List.of(1L), "g", 0L)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> lineService.bulkRemoveLineItems(id, new BulkLineItemRemovalRequest(List.of(1L), 0L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private List<String> listed(String customerExternalId) {
        return service.list(PageRequest.of(0, 20), null, null, customerExternalId).stream()
                .map(item -> item.getQuoteNumber()).sorted().toList();
    }

    private Quote save(String number, String tenantId, String accountId) {
        return quotes.saveAndFlush(Quote.builder().quoteNumber(number).name(number).tenantId(tenantId)
                .customerExternalId(accountId).status(QuoteStatus.DRAFT).durationInMonths(12).currency("USD")
                .build());
    }

    private static void signIn(String tenantId, String accountId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("user").claim("scp", "cpq")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (tenantId != null) {
            jwt.claim("tid", tenantId);
        }
        if (accountId != null) {
            jwt.claim("account_id", accountId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority("ROLE_User"))));
    }
}
