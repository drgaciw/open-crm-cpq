package com.opencrm.order.saga.port;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.CancelOrderCommand;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.common.event.dto.SubmitOrderCommand;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaCommand;
import com.opencrm.order.saga.model.SagaStepDirection;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Transactional outbox implementation of {@link SagaCommandPort} (DRG-464 Q2(b), ADR-025, ADR-026).
 *
 * <p>Publishes {@code SUBMIT_ORDER} ({@link EventContractRegistry#SUBMIT_ORDER_V1}) and {@code CANCEL_ORDER}
 * ({@link EventContractRegistry#CANCEL_ORDER_V1}) to {@code orders.outbox_events} inside the saga engine's active
 * database transaction. Future steps whose ADR-026 command contracts belong to later stories
 * ({@code CREATE_CONTRACT}/{@code VOID_CONTRACT}, {@code CREATE_BILLING_SCHEDULE}, {@code IDENTIFY_OBLIGATIONS})
 * are logged without inventing unapproved topics.
 */
@Slf4j
public class OutboxSagaCommandPort implements SagaCommandPort {

    public static final String AGGREGATE_TYPE = "Saga";

    private final OutboxEventPublisher outboxEventPublisher;
    private final ObjectMapper objectMapper;

    public OutboxSagaCommandPort(OutboxEventPublisher outboxEventPublisher, ObjectMapper objectMapper) {
        this.outboxEventPublisher = outboxEventPublisher;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void dispatch(SagaCommand command) {
        if (command.step() == Q2rSagaStep.SUBMIT_ORDER && command.direction() == SagaStepDirection.FORWARD) {
            QuoteAcceptedEvent quoteEvent = parseQuoteAccepted(command.payloadJson());
            SubmitOrderCommand payload = toSubmitOrderCommand(command, quoteEvent);
            outboxEventPublisher.publish(
                    AGGREGATE_TYPE,
                    command.correlationId(),
                    EventContractRegistry.SUBMIT_ORDER_V1,
                    payload,
                    command.commandId());
            log.info("Queued SubmitOrder commandId={} sagaId={} quoteId={} attempt={} in outbox",
                    command.commandId(), command.sagaId(), command.correlationId(), command.attempt());
            return;
        }

        if (command.step() == Q2rSagaStep.SUBMIT_ORDER && command.direction() == SagaStepDirection.COMPENSATION) {
            CancelOrderCommand payload = new CancelOrderCommand(
                    command.commandId().toString(),
                    command.sagaId().toString(),
                    command.step().name(),
                    command.attempt(),
                    command.deadlineAt(),
                    command.tenantId(),
                    command.correlationId(),
                    null,
                    "Saga compensation for quote " + command.correlationId());
            outboxEventPublisher.publish(
                    AGGREGATE_TYPE,
                    command.correlationId(),
                    EventContractRegistry.CANCEL_ORDER_V1,
                    payload,
                    command.commandId());
            log.info("Queued CancelOrder commandId={} sagaId={} quoteId={} attempt={} in outbox",
                    command.commandId(), command.sagaId(), command.correlationId(), command.attempt());
            return;
        }

        log.info("Saga command deferred (no ADR-026 command contract yet): sagaId={} step={} direction={} command={} commandId={} attempt={}",
                command.sagaId(), command.step(), command.direction(), command.commandName(),
                command.commandId(), command.attempt());
    }

    private QuoteAcceptedEvent parseQuoteAccepted(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return new QuoteAcceptedEvent();
        }
        try {
            return objectMapper.readValue(payloadJson, QuoteAcceptedEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize persisted QuoteAcceptedEvent for SubmitOrder", e);
        }
    }

    private static SubmitOrderCommand toSubmitOrderCommand(SagaCommand command, QuoteAcceptedEvent quote) {
        String quoteId = quote.getQuoteId() != null && !quote.getQuoteId().isBlank()
                ? quote.getQuoteId() : command.correlationId();
        String tenantId = command.tenantId() != null ? command.tenantId() : quote.getTenantId();
        String customerId = quote.getCustomerId();
        if ((customerId == null || customerId.isBlank()) && quote.getCustomer() != null) {
            customerId = quote.getCustomer().getCustomerId();
        }
        String currencyCode = quote.getCurrencyCode();
        if ((currencyCode == null || currencyCode.isBlank()) && quote.getPricing() != null) {
            currencyCode = quote.getPricing().getCurrencyCode();
        }
        BigDecimal totalAmount = quote.getTotalAmount();
        if (totalAmount == null && quote.getPricing() != null) {
            totalAmount = quote.getPricing().getTotalAmount();
        }
        List<SubmitOrderCommand.OrderLineInput> lineItems = quote.getLineItems() == null
                ? null
                : quote.getLineItems().stream()
                        .map(line -> new SubmitOrderCommand.OrderLineInput(
                                line.getLineUuid(),
                                line.getProductExternalId(),
                                line.getProductName(),
                                line.getQuantity(),
                                line.getUnitPrice(),
                                line.getExtendedAmount() != null ? line.getExtendedAmount() : line.getNetPrice()))
                        .toList();

        return new SubmitOrderCommand(
                command.commandId().toString(),
                command.sagaId().toString(),
                command.step().name(),
                command.attempt(),
                command.deadlineAt(),
                tenantId,
                quoteId,
                customerId,
                currencyCode,
                totalAmount,
                lineItems);
    }
}
