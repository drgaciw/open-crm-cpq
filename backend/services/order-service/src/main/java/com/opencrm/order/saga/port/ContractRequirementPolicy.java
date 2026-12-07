package com.opencrm.order.saga.port;

import com.opencrm.common.event.dto.QuoteAcceptedEvent;

/**
 * Determines whether an accepted quote requires executing the conditional {@code CREATE_CONTRACT} step
 * before {@code SUBMIT_ORDER} (ADR-024 D-03 / O-3, DEC-002 OD-02).
 */
@FunctionalInterface
public interface ContractRequirementPolicy {
    boolean requiresContract(QuoteAcceptedEvent event);
}
