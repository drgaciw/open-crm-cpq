package com.opencrm.order.saga.port;

import com.opencrm.order.saga.model.SagaCommand;

/**
 * Transactional dispatch port for Quote-to-Revenue saga forward and compensation commands (DEC-002 OD-03).
 *
 * <p>Invoked inside the same database transaction as the {@code orders.saga_instance} and {@code orders.saga_step_log}
 * writes, with an active {@link com.opencrm.common.event.EventCorrelation} scope keyed by {@code quoteId}.
 * ADR-026 {@code COMMAND} registry contracts and Kafka command topics wait for DRG-464 (Accepted DRG-505 Q3).
 */
@FunctionalInterface
public interface SagaCommandPort {
    void dispatch(SagaCommand command);
}
