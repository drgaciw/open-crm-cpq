package com.opencrm.contract.service;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;

/** DRG-469 RED stub: the shared PENDING to ACTIVE transition. Emission lands in the GREEN commit. */
@Service
public class SubscriptionActivationService {

    /** Which existing activation path made the transition. */
    public enum Source { API, ERP_SYNC }

    private final OutboxEventPublisher outbox;
    private final SubscriptionRatePeriodRepository rates;
    private final ContractLineRepository contractLines;
    private final Clock clock;

    @Autowired
    public SubscriptionActivationService(OutboxEventPublisher outbox, SubscriptionRatePeriodRepository rates,
                                         ContractLineRepository contractLines) {
        this(outbox, rates, contractLines, Clock.systemUTC());
    }

    public SubscriptionActivationService(OutboxEventPublisher outbox, SubscriptionRatePeriodRepository rates,
                                         ContractLineRepository contractLines, Clock clock) {
        this.outbox = outbox;
        this.rates = rates;
        this.contractLines = contractLines;
        this.clock = clock;
    }

    /** The stable event id of a subscription's one activation. */
    public static UUID eventIdFor(String subscriptionNumber) {
        return UUID.nameUUIDFromBytes(("SubscriptionActivated:v1:" + subscriptionNumber)
                .getBytes(StandardCharsets.UTF_8));
    }

    public void activate(Subscription subscription, Source source) {
        subscription.activate();
    }
}
