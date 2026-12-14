package com.opencrm.pricing.lines;

import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallAttribution;
import com.opencrm.pricing.waterfall.WaterfallStepType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The waterfall steps of one priced line. The quote waterfall attributes steps to ramp lines only, so a flat line's
 * steps are derived here from its priced result without exposing any cost-basis or margin metadata (DRG-981) while
 * preserving recorded {@link BigDecimal} scale (DRG-979).
 */
public final class LineWaterfall {

    private LineWaterfall() {
    }

    public static List<PricingWaterfallStep> steps(int lineIndex, PricingLineResult line, List<PricingWaterfallStep> quoteSteps) {
        if (line == null) {
            return List.of();
        }
        if (line.getPricedPeriods() != null) {
            return rampSteps(lineIndex, quoteSteps == null ? List.of() : quoteSteps);
        }
        if (line.getListPrice() == null || line.getFinalPrice() == null || line.getQuantity() == null) {
            return List.of();
        }
        List<PricingWaterfallStep> steps = new ArrayList<>();
        String revision = WaterfallAttribution.revision(line);
        String reason = WaterfallAttribution.reason(line);
        if (line.getPool() != null) {
            BigDecimal units = BigDecimal.valueOf(line.getQuantity());
            for (var element : line.getPool().elements()) {
                var applied = step(lineIndex, line, element.stepType(), element.description(),
                        element.amount().multiply(units), element.runningUnitPrice().multiply(units), revision, reason);
                applied.setRuleId(element.ruleId());
                steps.add(applied);
            }
            steps.add(step(lineIndex, line, WaterfallStepType.NET_PRICE, "Net price",
                    line.getFinalPrice(), line.getFinalPrice(), revision, reason));
            return List.copyOf(steps);
        }
        BigDecimal running = line.getListPrice().multiply(BigDecimal.valueOf(line.getQuantity()));
        steps.add(step(lineIndex, line, WaterfallStepType.LIST_PRICE, "List price x quantity", running, running, revision, reason));
        ContractedUnitPrice contracted = line.getContractedPrice();
        if (contracted != null && contracted.unitPrice() != null) {
            BigDecimal negotiated = contracted.unitPrice().multiply(BigDecimal.valueOf(line.getQuantity()));
            PricingWaterfallStep applied = step(lineIndex, line, WaterfallStepType.BASE_PRICE, "Contracted price",
                    negotiated.subtract(running), negotiated, revision, reason);
            applied.setRuleId(contracted.contractedPriceId());
            steps.add(applied);
            running = negotiated;
        }
        BigDecimal discount = zeroIfNull(line.getDiscountAmount());
        if (discount.signum() != 0) {
            running = running.subtract(discount);
            steps.add(step(lineIndex, line, WaterfallStepType.DISCOUNT, "Discount", discount.negate(), running, revision, reason));
        }
        BigDecimal surcharge = zeroIfNull(line.getSurchargeAmount());
        if (surcharge.signum() != 0) {
            running = running.add(surcharge);
            steps.add(step(lineIndex, line, WaterfallStepType.SURCHARGE, "Surcharge", surcharge, running, revision, reason));
        }
        // Rules may set the final price directly; the difference is shown rather than hidden.
        BigDecimal rest = line.getFinalPrice().subtract(running);
        if (rest.signum() != 0) {
            steps.add(step(lineIndex, line,
                    rest.signum() < 0 ? WaterfallStepType.DISCOUNT : WaterfallStepType.SURCHARGE,
                    "Rule adjustment", rest, line.getFinalPrice(), revision, reason));
        }
        steps.add(step(lineIndex, line, WaterfallStepType.NET_PRICE, "Net price",
                line.getFinalPrice(), line.getFinalPrice(), revision, reason));
        return List.copyOf(steps);
    }

    /** The quote waterfall's running total carries across ramp lines; take the earlier lines' total back out. */
    private static List<PricingWaterfallStep> rampSteps(int lineIndex, List<PricingWaterfallStep> quoteSteps) {
        BigDecimal earlier = zeroIfNull(quoteSteps.stream()
                .filter(step -> step.getLineIndex() != null && step.getLineIndex() < lineIndex)
                // Flat managed lines have their own totals. Only ramp amounts and credits affect the period total.
                .filter(step -> step.getStepType() == WaterfallStepType.PERIOD_SELECTION
                        || "hybrid-migration-credit".equals(step.getRuleId()))
                .reduce((_, next) -> next)
                .map(pricingWaterfallStep -> pricingWaterfallStep.getRunningTotal())
                .orElse(null));
        return quoteSteps.stream()
                .filter(step -> Integer.valueOf(lineIndex).equals(step.getLineIndex()))
                .map(step -> earlier.signum() == 0 ? step : PricingWaterfallStep.builder()
                        .stepType(step.getStepType())
                        .description(step.getDescription())
                        .amount(step.getAmount())
                        .runningTotal(step.getRunningTotal().subtract(earlier))
                        .ruleId(step.getRuleId())
                        .ruleName(step.getRuleName())
                        .lineIndex(step.getLineIndex())
                        .productExternalId(step.getProductExternalId())
                        .revision(step.getRevision())
                        .reason(step.getReason())
                        .build())
                .toList();
    }

    private static PricingWaterfallStep step(int lineIndex, PricingLineResult line, WaterfallStepType type,
                                             String description, BigDecimal amount, BigDecimal running,
                                             String revision, String reason) {
        return PricingWaterfallStep.builder()
                .stepType(type)
                .description(description)
                .amount(amount)
                .runningTotal(running)
                .lineIndex(lineIndex)
                .productExternalId(line.getProductExternalId())
                .revision(revision)
                .reason(reason)
                .build();
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
