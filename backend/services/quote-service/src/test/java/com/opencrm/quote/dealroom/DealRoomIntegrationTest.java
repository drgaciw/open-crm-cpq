package com.opencrm.quote.dealroom;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteService;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real PostgreSQL: V1_26, Hibernate validation, single use under concurrency and rollback. */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = DealRoomIntegrationTest.PersistenceConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.default_schema=quote", "spring.flyway.enabled=true",
        "spring.flyway.schemas=quote", "spring.flyway.default-schema=quote",
        "spring.datasource.hikari.maximum-pool-size=4", "spring.datasource.hikari.minimum-idle=1",
        "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
})
class DealRoomIntegrationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = "com.opencrm.quote")
    @EnableJpaRepositories(basePackages = {"com.opencrm.quote.quote", "com.opencrm.quote.lineitem",
            "com.opencrm.quote.dealroom"})
    static class PersistenceConfiguration {
    }

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired QuoteRepository quotes;
    @Autowired QuoteLineItemRepository lines;
    @Autowired DealRoomShareRepository shares;
    @Autowired DealRoomActivityRepository activities;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;

    private TransactionTemplate tx;
    private QuoteService quoteService;
    private DealRoomService service;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        quoteService = mock(QuoteService.class);
        service = new DealRoomService(quotes, lines, shares, activities, quoteService,
                new CurrentActor("service:quote-service", true));
    }

    @Test
    void tokenSurvivesReloadIsStoredHashedAndWorksOnce() {
        Long quoteId = sentQuote();
        DealRoomShareDto share = tx.execute(status -> service.share(quoteId));
        assertThat(jdbc.queryForObject("select token_hash from quote.quote_deal_room_shares where id = ?",
                String.class, share.shareId())).hasSize(64).isNotEqualTo(share.acceptanceToken());
        tx.executeWithoutResult(status -> service.comment(quoteId, "question"));

        tx.executeWithoutResult(status -> service.captureAcceptance(quoteId, share.acceptanceToken()));

        assertThatThrownBy(() -> tx.executeWithoutResult(
                status -> service.captureAcceptance(quoteId, share.acceptanceToken())))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("ACCEPTANCE_TOKEN_CONSUMED"));
        // A caller-supplied sort on an unknown property is ignored rather than failing the query.
        List<DealRoomActivityDto> timeline = tx.execute(status -> service.activity(quoteId, PageRequest.of(0, 10, Sort.by("nope")))
                .getContent());
        assertThat(timeline).extracting(DealRoomActivityDto::type).containsExactly(
                DealRoomActivityType.ACCEPTED, DealRoomActivityType.COMMENT, DealRoomActivityType.SHARED);
    }

    @Test
    void aRefusedAcceptanceLeavesTheTokenUnused() {
        Long quoteId = sentQuote();
        DealRoomShareDto share = tx.execute(status -> service.share(quoteId));
        when(quoteService.accept(quoteId)).thenThrow(new BusinessException("refused", "REFUSED"));

        assertThatThrownBy(() -> tx.executeWithoutResult(
                status -> service.captureAcceptance(quoteId, share.acceptanceToken())))
                .isInstanceOf(BusinessException.class);

        assertThat(jdbc.queryForObject("select consumed_at from quote.quote_deal_room_shares where id = ?",
                Object.class, share.shareId())).isNull();
    }

    @Test
    void sharingAgainRevokesTheEarlierTokenAndOnlyOneStaysOpen() {
        Long quoteId = sentQuote();
        DealRoomShareDto first = tx.execute(status -> service.share(quoteId));
        tx.executeWithoutResult(status -> service.share(quoteId));

        assertThatThrownBy(() -> tx.executeWithoutResult(
                status -> service.captureAcceptance(quoteId, first.acceptanceToken())))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("ACCEPTANCE_TOKEN_REVOKED"));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> shares.saveAndFlush(DealRoomShare.builder()
                .quoteId(quoteId).quoteVersion(0).quoteDigest("d".repeat(64)).tokenHash("e".repeat(64))
                .expiresAt(Instant.now().plusSeconds(60)).build())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aLineChangeAfterSharingMakesTheTokenStale() {
        Long quoteId = sentQuote();
        DealRoomShareDto share = tx.execute(status -> service.share(quoteId));
        jdbc.update("update quote.quote_line_items set quantity = quantity + 1 where quote_id = ?", quoteId);

        assertThatThrownBy(() -> tx.executeWithoutResult(
                status -> service.captureAcceptance(quoteId, share.acceptanceToken())))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("ACCEPTANCE_TOKEN_STALE_VERSION"));
    }

    @Test
    void twoConcurrentClaimsOfOneTokenProduceOneWinner() throws Exception {
        Long quoteId = sentQuote();
        Long shareId = tx.execute(status -> service.share(quoteId)).shareId();
        CountDownLatch ready = new CountDownLatch(2);

        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> claim = () -> tx.execute(status -> {
                ready.countDown();
                try {
                    ready.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return shares.consume(shareId, "caller", Instant.now());
            });
            var first = executor.submit(claim);
            var second = executor.submit(claim);

            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(0, 1);
        }
    }

    private Long sentQuote() {
        return tx.execute(status -> {
            Quote quote = quotes.save(Quote.builder()
                    .quoteNumber("Q-DR-" + UUID.randomUUID().toString().substring(0, 12)).name("deal room")
                    .customerExternalId("account-a").tenantId("tenant-a").status(QuoteStatus.SENT)
                    .validUntil(LocalDate.now().plusDays(30)).totalAmount(new BigDecimal("100"))
                    .build());
            lines.save(QuoteLineItem.builder().quote(quote).productExternalId("p-1").productName("Product")
                    .quantity(2).listPrice(new BigDecimal("50")).unitPrice(new BigDecimal("50"))
                    .netPrice(new BigDecimal("50")).extendedAmount(new BigDecimal("100"))
                    .build());
            return quote.getId();
        });
    }
}
