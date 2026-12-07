package com.opencrm.order.saga.port;

import com.opencrm.common.event.EventCorrelation;
import com.opencrm.order.saga.model.SagaCommand;
import lombok.extern.slf4j.Slf4j;

/**
 * Default DRG-505 command port implementation (DEC-002 OD-03, Accepted DRG-505 Q3):
 * the command intent and {@code commandId} are already atomically persisted in {@code orders.saga_step_log}
 * inside the caller's transaction. Until DRG-464 introduces ADR-026 {@code COMMAND} registry contracts and topics,
 * this adapter records structured dispatch telemetry without direct Kafka publishing or touching the event registry.
 */
@Slf4j
public class LoggingSagaCommandPort implements SagaCommandPort {

    @Override
    public void dispatch(SagaCommand command) {
        EventCorrelation.Context correlation = EventCorrelation.current().orElse(null);
        log.info(
                "Persisted saga command intent commandId={} sagaId={} step={} direction={} command={} attempt={} "
                        + "correlationId={} causationId={} activeCorrelationId={} deadlineAt={}",
                command.commandId(),
                command.sagaId(),
                command.step(),
                command.direction(),
                command.commandName(),
                command.attempt(),
                command.correlationId(),
                command.causationId(),
                correlation != null ? correlation.correlationId() : null,
                command.deadlineAt()
        );
    }
}
