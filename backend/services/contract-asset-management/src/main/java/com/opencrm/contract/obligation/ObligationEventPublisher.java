package com.opencrm.contract.obligation;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ObligationFulfilledEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Single outbox emitter for {@code ObligationFulfilled} (ADR-018 D9: exactly one publish call site). */
@Service
public class ObligationEventPublisher {

    static final String AGGREGATE_TYPE = "ContractObligation";

    private final OutboxEventPublisher publisher;

    public ObligationEventPublisher(OutboxEventPublisher publisher) {
        this.publisher = publisher;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishFulfilled(ObligationFulfilledEvent event) {
        publisher.publish(AGGREGATE_TYPE, event.obligationId(), EventContractRegistry.OBLIGATION_FULFILLED_V1, event);
    }
}
