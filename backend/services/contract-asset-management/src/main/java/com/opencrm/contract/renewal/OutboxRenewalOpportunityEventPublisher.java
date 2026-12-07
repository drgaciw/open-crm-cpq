package com.opencrm.contract.renewal;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single outbox emitter for {@code RenewalOpportunityCreated} v1 inside {@code contract-asset-management}
 * (ADR-018 D9: exactly one publish call site; DRG-462 / BC-07-05).
 *
 * <p>Executes inside the caller's active database transaction ({@link Propagation#MANDATORY}) so the
 * {@code renewal_opportunities} row and the {@code outbox_events} row commit or roll back atomically while
 * {@code opencrm.outbox.relay.enabled} stays {@code false}.
 */
@Service
public class OutboxRenewalOpportunityEventPublisher implements RenewalOpportunityEventPort {

    static final String AGGREGATE_TYPE = "RenewalOpportunity";

    private final OutboxEventPublisher outboxEventPublisher;

    public OutboxRenewalOpportunityEventPublisher(OutboxEventPublisher outboxEventPublisher) {
        this.outboxEventPublisher = outboxEventPublisher;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void publishCreated(RenewalOpportunityCreatedPayload payload) {
        RenewalOpportunityCreatedEvent event = new RenewalOpportunityCreatedEvent(
                payload.renewalOpportunityId(),
                payload.contractId(),
                payload.contractNumber(),
                payload.tenantId(),
                payload.customerAccountId(),
                payload.customerExternalId(),
                payload.currentEndDate(),
                payload.renewalStartDate(),
                payload.renewalEndDate(),
                payload.renewalTermMonths(),
                payload.currencyCode(),
                payload.priorArr(),
                payload.upliftedArr(),
                payload.upliftMode(),
                payload.upliftPercentPoints(),
                payload.upliftBasis(),
                payload.upliftPrecedenceLevel(),
                payload.capApplied(),
                payload.floorApplied(),
                payload.renewalPolicyId(),
                payload.renewalPolicyVersion(),
                payload.createdBy(),
                payload.createdAt());

        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                payload.renewalOpportunityId(),
                EventContractRegistry.RENEWAL_OPPORTUNITY_CREATED_V1,
                event);
    }
}
