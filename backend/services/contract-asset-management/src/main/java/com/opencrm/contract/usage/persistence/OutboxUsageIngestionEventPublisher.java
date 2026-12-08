package com.opencrm.contract.usage.persistence;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.UsageIngestedEvent;
import com.opencrm.contract.usage.ingestion.UsageIngestionEventPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single outbox emitter for {@code UsageIngested} v1 inside {@code contract-asset-management}
 * (ADR-018 D5/D9: exactly one publish call site; DRG-470 / BC-09-02).
 *
 * <p>Automatically replaces Wave 09's {@code @ConditionalOnMissingBean} {@code LoggingUsageIngestionEventPort}
 * and commits atomically inside {@code UsageIngestionService#ingest}'s active database transaction while
 * {@code opencrm.outbox.relay.enabled} stays {@code false}.</p>
 */
@Service
public class OutboxUsageIngestionEventPublisher implements UsageIngestionEventPort {

    static final String AGGREGATE_TYPE = "UsageRecord";

    private final OutboxEventPublisher outboxEventPublisher;

    public OutboxUsageIngestionEventPublisher(OutboxEventPublisher outboxEventPublisher) {
        this.outboxEventPublisher = outboxEventPublisher;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void publishIngested(UsageIngestedEvent event) {
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                event.usageRecordId(),
                EventContractRegistry.USAGE_INGESTED_V1,
                event);
    }
}
