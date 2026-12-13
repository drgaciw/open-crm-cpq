package com.opencrm.crm.event;

import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.dto.QuoteAcceptedCrmMessage;
import com.opencrm.crm.deal.Deal;
import com.opencrm.crm.deal.DealCurrencyConverter;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.deal.DealStage;
import com.opencrm.crm.outbox.CrmDomainEvents;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Applies quote-accepted side effects to CRM deals inside a transaction.
 *
 * <p>Called by both quote-accepted listeners during the ADR-018 D8 dual run (Redis and Kafka). Deduplication happens
 * here in the deal transaction. Only an identified quote for an open opportunity can claim an inbox key.
 * The claim commits or rolls back with the versioned update. A redelivery can still apply after a missing
 * opportunity becomes available.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuoteAcceptedDealProcessor {

    private final DealRepository dealRepository;
    private final KafkaInbox inbox;
    private final DealCurrencyConverter currencyConverter;
    private final CrmDomainEvents domainEvents;

    /**
     * Marks the deal WON from quote acceptance fields, once per quote.
     *
     * @return the outcome recorded by the Redis or Kafka listener
     */
    @Transactional
    public QuoteAcceptedOutcome applyWinFromQuote(QuoteAcceptedCrmMessage event, String dealExternalId) {
        String quoteId = acceptedQuoteId(event);
        if (quoteId == null) {
            return QuoteAcceptedOutcome.INVALID_QUOTE;
        }
        Optional<Deal> deal = dealRepository.findByUuid(dealExternalId).filter(candidate -> !candidate.isDeleted());
        if (deal.isEmpty()) {
            log.warn("No active deal with UUID {} for quote {}, nothing claimed",
                    dealExternalId, safeQuoteLabel(event));
            return QuoteAcceptedOutcome.DEAL_NOT_FOUND;
        }
        Deal opportunity = deal.get();
        // Replays may arrive on the other channel long after the original inbox entry expires.
        if (opportunity.getStage() == DealStage.WON && quoteId.equals(opportunity.getAcceptedQuoteId())) {
            return QuoteAcceptedOutcome.DUPLICATE;
        }
        if (opportunity.getStage() == DealStage.WON || opportunity.getStage() == DealStage.LOST) {
            return QuoteAcceptedOutcome.CLOSED;
        }
        String key = QuoteAcceptedIdempotency.dedupeKey(event, dealExternalId);
        if (!inbox.claimKey(QuoteAcceptedIdempotency.CLAIM_NAMESPACE, key)) {
            log.info("Quote acceptance {} already applied to deal {}; skipping", key, dealExternalId);
            return QuoteAcceptedOutcome.DUPLICATE;
        }
        applyToDeal(opportunity, event, quoteId);
        return QuoteAcceptedOutcome.APPLIED;
    }

    private void applyToDeal(Deal deal, QuoteAcceptedCrmMessage event, String quoteId) {
        DealStage previousStage = deal.getStage();
        deal.setAcceptedQuoteId(quoteId);
        deal.markWon();
        if (event.getAcceptedAt() != null) {
            deal.setWonAt(event.getAcceptedAt());
        }
        if (event.getTotalAmount() != null) {
            deal.setAmount(event.getTotalAmount());
        }
        if (event.getCurrency() != null && !event.getCurrency().isBlank()) {
            deal.setCurrency(event.getCurrency());
        }
        // ADR-032 D-03: freeze the base amount at close, after the accepted amount and currency are applied.
        // Value the rate at acceptance time so a delayed or retried event does not pick up a later rate.
        // A missing acceptedAt falls back to processing time inside the converter.
        currencyConverter.freeze(deal, event.getAcceptedAt());
        dealRepository.save(deal);
        domainEvents.dealTransition(deal, previousStage);
        String amountLog = event.getTotalAmount() != null ? event.getTotalAmount().toPlainString() : "n/a";
        log.info("Updated deal {} to WON from quote {} (amount={})",
                deal.getUuid(),
                safeQuoteLabel(event),
                amountLog);
    }

    /**
     * The message already carries the quote id. Prefer the stable quote UUID, then the quote number.
     */
    private static String acceptedQuoteId(QuoteAcceptedCrmMessage event) {
        if (event.getQuoteUuid() != null && !event.getQuoteUuid().isBlank()) {
            return event.getQuoteUuid();
        }
        if (event.getQuoteNumber() != null && !event.getQuoteNumber().isBlank()) {
            return event.getQuoteNumber();
        }
        return null;
    }

    private static String safeQuoteLabel(QuoteAcceptedCrmMessage event) {
        if (event.getQuoteNumber() != null && !event.getQuoteNumber().isBlank()) {
            return event.getQuoteNumber();
        }
        if (event.getQuoteUuid() != null && !event.getQuoteUuid().isBlank()) {
            return event.getQuoteUuid();
        }
        return "(unknown)";
    }
}
