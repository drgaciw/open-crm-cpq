package com.opencrm.pricing.lines;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.LinesPricedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.pooling.QuantityPooling;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pricing, the LinesPriced outbox row and the BC-20 entry, all or nothing. Serializable because the audit chain
 * append requires it and joins this transaction.
 */
@Component
@RequiredArgsConstructor
class PriceLinesTransaction {

    static final String AGGREGATE_TYPE = "PricedLines";

    private final PricingExecutionService pricingExecutionService;
    private final CurrencyRounding rounding;
    private final OutboxEventPublisher outboxEventPublisher;
    private final AuditTrailService auditTrailService;
    private final CurrentActor currentActor;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ContractedPriceLookup contractedPriceLookup;

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public PriceLinesResponse price(PriceLinesRequest request) {
        PricingContext context = context(request);
        PricingResult result = pricingExecutionService.execute(context, PriceLinesCurrencyCheck.requiring(
                request.currency(),
                request.lines().stream().map(PriceLinesRequest.Line::productExternalId).toList()),
                QuantityPooling.requested(context) ? Map.of() : contractedPrices(request), request.configurationHash());
        PriceLinesResponse response = response(request, result);

        outboxEventPublisher.publish(AGGREGATE_TYPE, response.pricingId(), EventContractRegistry.LINES_PRICED_V1,
                event(response, request.currency()), UUID.fromString(response.pricingId()));

        auditTrailService.append(new AppendAuditEntryCommand(
                SecurityUtils.getCurrentUser().map(UserContext::getTenantId).orElse(null),
                AGGREGATE_TYPE,
                response.pricingId(),
                currentActor.id(),
                "LinesPriced",
                json(response),
                response.pricedAt()));
        return response;
    }

    /** The account's negotiated prices for the flat lines, as of the requested pricing date (DRG-436). */
    private Map<String, ContractedUnitPrice> contractedPrices(PriceLinesRequest request) {
        Map<String, ContractedUnitPrice> prices = new HashMap<>();
        for (PriceLinesRequest.Line line : request.lines()) {
            if (line.schedule() == null || line.schedule().isEmpty()) {
                contractedPriceLookup.find(request.customerExternalId(), line.productExternalId(),
                                request.currency(), request.pricingDate())
                        .ifPresent(price -> prices.put(line.productExternalId(),
                                new ContractedUnitPrice(
                                        price.unitPrice(),
                                        price.id(),
                                        price.applicationMode(),
                                        price.allowedAdjustments())));
            }
        }
        return prices;
    }

    private static PricingContext context(PriceLinesRequest request) {
        return PricingContext.builder()
                .customerExternalId(request.customerExternalId())
                .quoteExternalId(request.quoteExternalId())
                .region(request.region())
                .currency(request.currency())
                .durationInMonths(request.durationInMonths())
                .pricingDate(request.pricingDate())
                .termStartDate(request.termStartDate())
                .subscriptionType(request.subscriptionType())
                .lineItems(request.lines().stream()
                        .map(line -> PricingLineRequest.builder()
                                .productExternalId(line.productExternalId())
                                .quantity(line.quantity())
                                .lineItemType(line.lineItemType())
                                .billingFrequency(line.billingFrequency())
                                .schedule(line.schedule())
                                .pool(line.pool())
                                .build())
                        .toList())
                .build();
    }

    private PriceLinesResponse response(PriceLinesRequest request, PricingResult result) {
        List<PriceLinesResponse.Line> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int index = 0; index < result.getLineResults().size(); index++) {
            PricingLineResult line = result.getLineResults().get(index);
            BigDecimal amount = rounding.round(line.getFinalPrice(), request.currency());
            total = total.add(amount);
            lines.add(new PriceLinesResponse.Line(index, line.getProductExternalId(), line.getQuantity(),
                    LineWaterfall.steps(index, line, result.getWaterfall().getSteps()),
                    new PriceLinesResponse.Money(amount, request.currency()), line.getPricedPeriods(), line.getPool()));
        }
        Instant pricedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return new PriceLinesResponse(UUID.randomUUID().toString(), request.configurationHash(),
                request.customerExternalId(), request.quoteExternalId(), request.durationInMonths(),
                request.pricingDate(), pricedAt, List.copyOf(lines),
                new PriceLinesResponse.Money(rounding.round(total, request.currency()), request.currency()),
                result.getApprovalState(), result.getExplanationCodes());
    }

    private static LinesPricedEvent event(PriceLinesResponse response, String currency) {
        return new LinesPricedEvent(response.pricingId(), response.configurationHash(),
                response.customerExternalId(), response.quoteExternalId(), currency, response.durationInMonths(),
                response.pricingDate(), response.pricedAt(), response.total().amount(), response.approvalState(),
                response.lines().stream()
                        .map(line -> new LinesPricedEvent.Line(line.lineIndex(), line.productExternalId(),
                                line.quantity(), line.finalPrice().amount()))
                        .toList());
    }

    private String json(PriceLinesResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new BusinessException("Priced lines could not be recorded", "PRICE_LINES_AUDIT_FAILED");
        }
    }
}
