package com.opencrm.crm.event;

import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.dto.QuoteAcceptedCrmMessage;
import com.opencrm.crm.BaseIntegrationTest;
import com.opencrm.crm.deal.Deal;
import com.opencrm.crm.deal.DealLoseRequest;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.deal.DealService;
import com.opencrm.crm.deal.DealStage;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpportunityAcceptancePersistenceIntegrationTest extends BaseIntegrationTest {
    private static final Instant ACCEPTED = Instant.parse("2026-04-01T08:00:00Z");

    @Autowired private DealRepository deals;
    @Autowired private DealService service;
    @Autowired private QuoteAcceptedDealProcessor processor;
    @Autowired private TransactionTemplate transactions;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;

    private Deal opportunity;
    private QuoteAcceptedCrmMessage acceptance;

    @BeforeEach
    void seedOpportunity() {
        opportunity = deals.saveAndFlush(Deal.builder().name("Acceptance replay")
                .stage(DealStage.PROPOSAL).probability(60).amount(new BigDecimal("80.00")).currency("USD").build());
        acceptance = QuoteAcceptedCrmMessage.builder().dealExternalId(opportunity.getUuid())
                .quoteUuid(UUID.randomUUID().toString()).quoteNumber("Q-7").acceptedAt(ACCEPTED)
                .totalAmount(new BigDecimal("129.95")).currency("USD").build();
    }

    @Test
    void rollbackReleasesTheClaimAndReplayCommitsOneClosure() {
        var before = persistedClosure();
        transactions.executeWithoutResult(status -> {
            assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.APPLIED);
            entityManager.flush();
            assertThat(persistedClosure()).containsEntry("stage", "WON");
            assertClaims(1);
            assertClosureEvents(1);
            status.setRollbackOnly();
        });

        assertThat(persistedClosure()).isEqualTo(before);
        assertClaims(0);
        assertClosureEvents(0);
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.APPLIED);
        var committed = persistedClosure();
        assertThat(committed).containsEntry("stage", "WON").containsEntry("accepted_quote_id", acceptance.getQuoteUuid());
        assertThat((BigDecimal) committed.get("base_amount")).isEqualByComparingTo("129.95");
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.DUPLICATE);
        assertThat(persistedClosure()).isEqualTo(committed);
        assertClaims(1);
        assertClosureEvents(1);
    }

    @Test
    void staleWriterRollsBackItsClaimAndCannotReverseAnIndependentLossOnRetry() {
        // Suspend the transaction that read PROPOSAL and commit a loss on another connection.
        var competing = new TransactionTemplate(transactionManager);
        competing.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            var stale = deals.findByUuid(opportunity.getUuid()).orElseThrow();
            competing.executeWithoutResult(inner -> service.lose(opportunity.getId(), new DealLoseRequest("Budget")));
            assertThat(stale.getStage()).isEqualTo(DealStage.PROPOSAL);
            apply();
        })).isInstanceOf(OptimisticLockingFailureException.class);

        var lost = persistedClosure();
        assertThat(lost).containsEntry("stage", "LOST").containsEntry("lost_reason", "Budget");
        assertClaims(0);
        assertClosureEvents(1);
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.CLOSED);
        assertThat(persistedClosure()).isEqualTo(lost);
        assertClaims(0);
        assertClosureEvents(1);
    }

    @Test
    void earlierAcceptanceCannotOverwriteAnotherQuotesFrozenWin() {
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.APPLIED);
        var won = persistedClosure();
        acceptance.setQuoteUuid(UUID.randomUUID().toString());
        acceptance.setAcceptedAt(ACCEPTED.minusSeconds(3600));
        acceptance.setTotalAmount(new BigDecimal("999.99"));
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.CLOSED);
        assertThat(persistedClosure()).isEqualTo(won);
        assertClaims(0);
        assertClosureEvents(1);
    }

    @Test
    void expiredInboxClaimDoesNotAllowAnAcceptedQuoteToRevalueTheWin() {
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.APPLIED);
        var won = persistedClosure();
        assertThat(jdbc.update("DELETE FROM crm.processed_events WHERE consumer_group = ? AND event_id = ?",
                QuoteAcceptedIdempotency.CLAIM_NAMESPACE, acceptance.getQuoteUuid())).isOne();

        acceptance.setTotalAmount(new BigDecimal("777.77"));
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.DUPLICATE);
        assertThat(persistedClosure()).isEqualTo(won);
        assertClaims(0);
        assertClosureEvents(1);
    }

    @Test
    void unidentifiedAcceptanceCannotReserveAFallbackKeyOrCloseTheOpportunity() {
        var before = persistedClosure();
        acceptance.setQuoteUuid(" ");
        acceptance.setQuoteNumber(null);
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.INVALID_QUOTE);
        assertThat(persistedClosure()).isEqualTo(before);
        assertClaims(0);
        assertClosureEvents(0);
    }

    @Test
    void archivedOpportunityIsUnchangedAndDoesNotConsumeTheClaim() {
        opportunity.softDelete();
        deals.saveAndFlush(opportunity);
        var archived = persistedClosure();
        assertThat(archived).containsEntry("is_deleted", true);
        assertThat(apply()).isEqualTo(QuoteAcceptedOutcome.DEAL_NOT_FOUND);
        assertThat(persistedClosure()).isEqualTo(archived);
        assertClaims(0);
        assertClosureEvents(0);
    }

    private QuoteAcceptedOutcome apply() {
        return processor.applyWinFromQuote(acceptance, opportunity.getUuid());
    }

    private Map<String, Object> persistedClosure() {
        return jdbc.queryForMap("""
                SELECT stage, version, is_deleted, accepted_quote_id, probability, amount, currency,
                       base_amount, base_weighted_amount, fx_rate_as_of, won_at, lost_at, lost_reason, actual_close_date
                FROM crm.deals WHERE uuid = ?
                """, opportunity.getUuid());
    }

    private void assertClaims(int expected) {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM crm.processed_events WHERE consumer_group = ? AND event_id = ?",
                Integer.class, QuoteAcceptedIdempotency.CLAIM_NAMESPACE,
                QuoteAcceptedIdempotency.dedupeKey(acceptance, opportunity.getUuid()))).isEqualTo(expected);
    }

    private void assertClosureEvents(int expectedPerTopic) {
        for (String topic : new String[]{KafkaTopics.DEAL_STAGE_CHANGED, KafkaTopics.DEAL_CLOSED}) {
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM crm.outbox_events WHERE aggregate_id = ? AND topic = ?",
                    Integer.class, opportunity.getUuid(), topic)).as(topic).isEqualTo(expectedPerTopic);
        }
    }
}
