package com.opencrm.order.fulfillment;

import java.util.UUID;

/**
 * Outbound dispatch port for per-line fulfillment forward and compensation commands (DRG-466 / ADR-027).
 */
public interface FulfillmentStepPort {

    void dispatch(Command command);

    record Command(
            UUID commandId,
            String tenantId,
            UUID orderId,
            UUID orderLineId,
            UUID fulfillmentRequestId,
            FulfillmentStep step,
            FulfillmentStepLogEntry.Direction direction,
            String commandName,
            int attempt
    ) {
    }
}
