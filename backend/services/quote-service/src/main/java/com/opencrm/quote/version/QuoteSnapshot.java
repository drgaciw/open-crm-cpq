package com.opencrm.quote.version;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.ramp.QuoteRampStep;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * DRG-450 / BC-05-04. The content of one quote version: the commercial header and the active lines as they stood.
 * Stored as JSON, so a frozen version does not change when the live quote does. The working version is built by the
 * same factory, so the two compare like for like.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record QuoteSnapshot(
        String quoteNumber, String name, String description, String customerExternalId, String dealExternalId,
        String status, String dealType, String subscriptionType, String currency, String region,
        Integer durationInMonths, LocalDate startDate, LocalDate endDate, LocalDate validUntil,
        String targetSubscriptionNumber, LocalDate subscriptionEffectiveDate, String continuationOperation,
        BigDecimal subtotal, BigDecimal totalDiscount, BigDecimal totalTax, BigDecimal totalAmount,
        BigDecimal arr, BigDecimal tcv, BigDecimal acv, BigDecimal exitArr,
        String approvalState, String approvalTier, Long approvalSubmissionId, boolean rampScheduleStale,
        String pricingWaterfallJson, String notes, List<Line> lines) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Line(
            Long lineItemId, String lineItemUuid, Integer lineNumber, String productExternalId, String productName,
            String productType, String lineItemType, Integer quantity, String unitOfMeasure, BigDecimal listPrice,
            BigDecimal unitPrice, BigDecimal discountRate, BigDecimal discountAmount, BigDecimal netPrice,
            BigDecimal extendedAmount, BigDecimal marginFraction, String billingFrequency, Integer sortOrder,
            String configurationHash, String groupName, String notes, String pricingExplanationCode,
            String pricingWaterfallJson, List<RampStep> rampSteps) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RampStep(int sequence, int startMonth, int months, int quantity, String priceBasis,
                           BigDecimal unitPrice, BigDecimal discountFraction) {
    }

    static QuoteSnapshot of(Quote q, List<QuoteLineItem> lines) {
        return new QuoteSnapshot(q.getQuoteNumber(), q.getName(), q.getDescription(), q.getCustomerExternalId(),
                q.getDealExternalId(), name(q.getStatus()), name(q.getDealType()), q.getSubscriptionType(),
                q.getCurrency(), q.getRegion(), q.getDurationInMonths(), q.getStartDate(), q.getEndDate(),
                q.getValidUntil(), q.getTargetSubscriptionNumber(), q.getSubscriptionEffectiveDate(),
                name(q.getContinuationOperation()), q.getSubtotal(), q.getTotalDiscount(), q.getTotalTax(),
                q.getTotalAmount(), q.getArr(), q.getTcv(), q.getAcv(), q.getExitArr(), name(q.getApprovalState()),
                q.getApprovalTier(), q.getApprovalSubmissionId(), q.isRampScheduleStale(),
                q.getPricingWaterfallJson(), q.getNotes(),
                lines.stream().filter(line -> !line.isDeleted()).map(QuoteSnapshot::line).toList());
    }

    private static Line line(QuoteLineItem l) {
        List<RampStep> steps = l.getRampSteps().stream()
                .filter(step -> !step.isDeleted())
                .sorted(Comparator.comparingInt((QuoteRampStep quoteRampStep) -> quoteRampStep.getSequence()))
                .map(s -> new RampStep(s.getSequence(), s.getStartMonth(), s.getMonths(), s.getQuantity(),
                        s.getPriceBasis(), s.getUnitPrice(), s.getDiscountFraction()))
                .toList();
        return new Line(l.getId(), l.getUuid(), l.getLineNumber(), l.getProductExternalId(), l.getProductName(),
                l.getProductType(), l.getLineItemType(), l.getQuantity(), l.getUnitOfMeasure(), l.getListPrice(),
                l.getUnitPrice(), l.getDiscountRate(), l.getDiscountAmount(), l.getNetPrice(), l.getExtendedAmount(),
                l.getMarginFraction(), l.getBillingFrequency(), l.getSortOrder(), l.getConfigurationHash(),
                l.getGroupName(), l.getNotes(), l.getPricingExplanationCode(), l.getPricingWaterfallJson(), steps);
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
