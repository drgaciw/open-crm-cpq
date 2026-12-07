package com.opencrm.quote.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuoteCreatedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.QuoteServiceApplication;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteExpiryJob;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteService;
import com.opencrm.quote.quote.QuoteStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.filter.annotation.TypeExcludeFilters;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-451 / BC-05-05 on real PostgreSQL with the quote Flyway schema: the EXPIRED status change and its
 * {@code QuoteExpired} outbox row commit together and roll back together, the scheduled sweep is idempotent, and a
 * quote past its validity date cannot be accepted.
 */
@Tag("integration")
@ActiveProfiles("test")
@TypeExcludeFilters(ExcludeSecurityManagementPortAppFilter.class)
@SpringBootTest(
        classes = QuoteServiceApplication.class,
        properties = {
            // Mirrors application.yml; the Surefire system property would otherwise drop the Event Hubs Kafka exclude.
            "spring.autoconfigure.exclude="
                    + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                    + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration",
            // The scheduled tick stays off; the test drives the sweep directly.
            "opencrm.quote.expiry.enabled=false",
            "opencrm.outbox.relay.enabled=false"
        })
@DisplayName("DRG-451: QuoteExpired is written in the expiry transaction (PostgreSQL)")
class QuoteExpiredOutboxIntegrationTest {

    private static final String TOPIC = "cpq.quote.expired";

    @Autowired QuoteRepository quotes;
    @Autowired QuoteService quoteService;
    @Autowired QuoteExpiryJob expiryJob;
    @Autowired OutboxEventPublisher outbox;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("the scheduled sweep expires a SENT quote past validUntil with one outbox row, and only that quote")
    void scheduledSweepCommitsExpiredStatusAndOneOutboxRow() throws Exception {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Quote due = quote(QuoteStatus.SENT, today.minusDays(2), "tenant-a");
        Quote stillValid = quote(QuoteStatus.SENT, today.plusDays(1), "tenant-a");
        Quote routed = quote(QuoteStatus.PENDING_APPROVAL, today.minusDays(2), "tenant-b");

        expiryJob.runOnce();

        assertThat(status(due)).isEqualTo(QuoteStatus.EXPIRED);
        assertThat(status(stillValid)).isEqualTo(QuoteStatus.SENT);
        assertThat(status(routed)).as("a quote waiting on a BC-04 approval is never expired by the job")
                .isEqualTo(QuoteStatus.PENDING_APPROVAL);
        assertThat(expiredRows(due)).isEqualTo(1L);
        assertThat(expiredRows(stillValid)).isZero();
        assertThat(expiredRows(routed)).isZero();

        var row = jdbc.queryForMap("SELECT uuid, aggregate_type, event_version, payload FROM outbox_events "
                + "WHERE aggregate_id=? AND topic=?", due.getQuoteNumber(), TOPIC);
        JsonNode payload = mapper.readTree(String.valueOf(row.get("payload")));
        assertThat(row.get("aggregate_type")).isEqualTo("Quote");
        assertThat(((Number) row.get("event_version")).intValue()).isEqualTo(1);
        assertThat(String.valueOf(row.get("uuid"))).as("envelope eventId equals payload eventId")
                .isEqualTo(payload.get("eventId").asText())
                .isEqualTo(QuoteService.expiredEventIdFor(due.getUuid()).toString());
        assertThat(payload.get("eventType").asText()).isEqualTo("QuoteExpired");
        assertThat(payload.get("trigger").asText()).isEqualTo("SCHEDULED");
        assertThat(payload.get("previousStatus").asText()).isEqualTo("SENT");
        assertThat(payload.get("tenantId").asText()).isEqualTo("tenant-a");
        assertThat(payload.get("quoteNumber").asText()).isEqualTo(due.getQuoteNumber());
        assertThat(payload.get("validUntil").asText()).isEqualTo(today.minusDays(2).toString());

        expiryJob.runOnce();

        assertThat(expiredRows(due)).as("a second sweep is a no-op").isEqualTo(1L);
    }

    @Test
    @DisplayName("manual expire: the status change and the outbox row roll back together")
    void manualExpireAndOutboxRowRollBackTogether() {
        Quote sent = quote(QuoteStatus.SENT, LocalDate.now(ZoneOffset.UTC).plusDays(5), "tenant-a");

        tx().executeWithoutResult(status -> {
            quoteService.expire(sent.getId());
            assertThat(expiredRows(sent)).isEqualTo(1L);
            status.setRollbackOnly();
        });

        assertThat(status(sent)).isEqualTo(QuoteStatus.SENT);
        assertThat(expiredRows(sent)).isZero();
    }

    @Test
    @DisplayName("an outbox write failure rolls the expiry back: no EXPIRED quote without its event")
    void outboxFailureRollsBackTheExpiry() {
        Quote sent = quote(QuoteStatus.SENT, LocalDate.now(ZoneOffset.UTC).minusDays(1), "tenant-a");
        // Occupy the expiry's stable envelope id, so the QuoteExpired outbox insert itself fails.
        tx().executeWithoutResult(status -> outbox.publish("Decoy", "decoy-" + sent.getQuoteNumber(),
                EventContractRegistry.QUOTE_CREATED_V1, new QuoteCreatedEvent(),
                QuoteService.expiredEventIdFor(sent.getUuid())));

        assertThatThrownBy(() -> quoteService.expire(sent.getId())).isInstanceOf(RuntimeException.class);

        assertThat(status(sent)).isEqualTo(QuoteStatus.SENT);
        assertThat(expiredRows(sent)).isZero();
    }

    @Test
    @DisplayName("accept of a quote past validUntil is refused with 409 and writes no QuoteAccepted row")
    void acceptPastValidityIsRefused() {
        Quote sent = quote(QuoteStatus.SENT, LocalDate.now(ZoneOffset.UTC).minusDays(1), "tenant-a");

        assertThatThrownBy(() -> quoteService.accept(sent.getId()))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(error.getErrorCode()).isEqualTo("QUOTE_VALIDITY_EXPIRED");
                });

        assertThat(status(sent)).isEqualTo(QuoteStatus.SENT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=?", Long.class,
                sent.getQuoteNumber())).isZero();
    }

    private Quote quote(QuoteStatus status, LocalDate validUntil, String tenant) {
        String identity = UUID.randomUUID().toString().substring(0, 8);
        return tx().execute(s -> quotes.saveAndFlush(Quote.builder()
                .quoteNumber("Q-451-" + identity)
                .name("DRG-451 fixture")
                .customerExternalId("CUST-451")
                .tenantId(tenant)
                .currency("USD")
                .durationInMonths(12)
                .status(status)
                .validUntil(validUntil)
                .build()));
    }

    private QuoteStatus status(Quote quote) {
        return tx().execute(s -> quotes.findById(quote.getId()).orElseThrow().getStatus());
    }

    private long expiredRows(Quote quote) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=? AND topic=?", Long.class,
                quote.getQuoteNumber(), TOPIC);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactions);
    }
}
