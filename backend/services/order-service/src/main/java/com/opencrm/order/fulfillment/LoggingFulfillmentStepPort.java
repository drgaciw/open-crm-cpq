package com.opencrm.order.fulfillment;

import lombok.extern.slf4j.Slf4j;

/**
 * Default logging implementation of {@link FulfillmentStepPort} (matching {@code LoggingSagaCommandPort}):
 * records structured dispatch telemetry without synchronous HTTP calls or new broker topics.
 */
@Slf4j
public class LoggingFulfillmentStepPort implements FulfillmentStepPort {

    @Override
    public void dispatch(Command command) {
        log.info(
                "Dispatched fulfillment command commandId={} tenantId={} orderId={} orderLineId={} "
                        + "fulfillmentRequestId={} step={} direction={} command={} attempt={}",
                command.commandId(),
                command.tenantId(),
                command.orderId(),
                command.orderLineId(),
                command.fulfillmentRequestId(),
                command.step(),
                command.direction(),
                command.commandName(),
                command.attempt()
        );
    }
}
