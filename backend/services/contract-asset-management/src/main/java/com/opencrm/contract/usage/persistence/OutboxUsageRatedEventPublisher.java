package com.opencrm.contract.usage.persistence;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.UsageRatedEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single outbox emitter for {@code UsageRated} v1 inside {@code contract-asset-management}
 * (ADR-018 D5/D9: exactly one publish call site; DRG-471 / BC-09-03).
 *
 * <p>Executes inside the caller's active {@code SERIALIZABLE} database transaction
 * ({@link Propagation#MANDATORY}) so the {@code rated_usage_periods} row, BC-20 {@code audit_entries}
 * row, and {@code outbox_events} row commit or roll back atomically while
 * {@code opencrm.outbox.relay.enabled} stays {@code false}.</p>
 */
@Service
public class OutboxUsageRatedEventPublisher {

    static final String AGGREGATE_TYPE = "RatedUsagePeriod";

    private final OutboxEventPublisher outboxEventPublisher;

    public OutboxUsageRatedEventPublisher(OutboxEventPublisher outboxEventPublisher) {
        this.outboxEventPublisher = outboxEventPublisher;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishRated(UsageRatedEvent event) {
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                event.ratedUsageId(),
                EventContractRegistry.USAGE_RATED_V1,
                event);
    }
}
