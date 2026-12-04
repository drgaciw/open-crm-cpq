package com.opencrm.contract.service;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.SubscriptionActivatedEvent;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * DRG-469 / BC-09-01. The one PENDING to ACTIVE transition of a subscription and the only publish site of
 * {@code SubscriptionActivated} v1 (ADR-018 D9). Both existing activation paths go through here: the HTTP activate
 * ({@link SubscriptionService#activate}, source {@code API}) and the ERP sync job after a successful sync (source
 * {@code ERP_SYNC}).
 *
 * <p>The status change and the outbox row share the caller's transaction (OQ6 A): if the outbox write fails, the
 * activation rolls back, with no compensation. A subscription that is not PENDING is refused by
 * {@link Subscription#activate()} before anything is written, so an already-ACTIVE subscription emits nothing (OQ5 A).
 */
@Service
public class SubscriptionActivationService {

    /** Outbox aggregate type; the aggregate key is the subscription number, as for {@code RampApplied}. */
    static final String AGGREGATE_TYPE = "Subscription";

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

    /**
     * The stable event id of a subscription's one activation. It is both the payload {@code eventId} and the outbox
     * envelope {@code eventId}, so a consumer's inbox claim (ADR-018 D6) dedupes any redelivery.
     */
    public static UUID eventIdFor(String subscriptionNumber) {
        return UUID.nameUUIDFromBytes(("SubscriptionActivated:v1:" + subscriptionNumber)
                .getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Moves a locked PENDING subscription to ACTIVE and writes its {@code SubscriptionActivated} outbox row.
     *
     * @throws IllegalStateException if the subscription is not PENDING; nothing is written
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void activate(Subscription subscription, Source source) {
        subscription.activate();
        UUID eventId = eventIdFor(subscription.getSubscriptionNumber());
        outbox.publish(AGGREGATE_TYPE, subscription.getSubscriptionNumber(),
                EventContractRegistry.SUBSCRIPTION_ACTIVATED_V1, event(subscription, source, eventId), eventId);
    }

    private SubscriptionActivatedEvent event(Subscription subscription, Source source, UUID eventId) {
        return SubscriptionActivatedEvent.builder()
                .eventId(eventId.toString())
                .eventType(SubscriptionActivatedEvent.EVENT_TYPE)
                .eventVersion(SubscriptionActivatedEvent.EVENT_VERSION)
                .occurredAt(clock.instant())
                .subscriptionUuid(subscription.getUuid())
                .subscriptionNumber(subscription.getSubscriptionNumber())
                .tenantId(text(subscription.getTenantId()))
                .customerId(subscription.getCustomerId())
                .customerAccountId(text(subscription.getCustomerAccountId()))
                .quoteId(subscription.getQuoteId())
                .contractId(text(subscription.getContractId()))
                .status(SubscriptionActivatedEvent.STATUS_ACTIVE)
                .startDate(subscription.getStartDate())
                .endDate(subscription.getEndDate())
                .activationSource(source.name())
                .lines(lines(subscription))
                .build();
    }

    /**
     * One entry per accepted line with a live rate period, sorted by line uuid so the payload is deterministic. The
     * canonical {@code contract_lines} id is looked up within the subscription's own tenant and is never synthesized:
     * without a tenant or a matching row it stays null.
     */
    private List<SubscriptionActivatedEvent.Line> lines(Subscription subscription) {
        UUID tenantId = subscription.getTenantId();
        return rates.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(
                        subscription.getId()).stream()
                .filter(period -> !period.isDeleted() && !period.isRetired())
                .map(SubscriptionRatePeriod::getAcceptedLineUuid)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .map(line -> SubscriptionActivatedEvent.Line.builder()
                        .acceptedLineUuid(line)
                        .contractLineId(tenantId == null ? null : contractLines
                                .findByTenantIdAndAcceptedLineUuid(tenantId, line)
                                .map(ContractLine::getId)
                                .map(UUID::toString)
                                .orElse(null))
                        .build())
                .toList();
    }

    private static String text(UUID value) {
        return value == null ? null : value.toString();
    }
}
