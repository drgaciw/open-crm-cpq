package com.opencrm.pricing.allocation;

import com.opencrm.pricing.allocation.DealAllocation.Share;
import com.opencrm.pricing.allocation.DealAllocationProperties.Eligibility;
import com.opencrm.pricing.allocation.DealAllocationProperties.Item;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.pooling.PoolEvidence;
import com.opencrm.pricing.pooling.PoolSchedule;
import com.opencrm.pricing.waterfall.PricingLineResult;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.opencrm.pricing.allocation.CommercialSplit.invalid;

/** Internal, extended economics for a single period. Never expose the cost basis or absolute floor. */
record AllocationBasis(Item item, PoolEvidence evidence, BigDecimal list, BigDecimal base,
                       BigDecimal extended, BigDecimal billed, BigDecimal bookFloor, BigDecimal cost,
                       String exclusion, boolean agreementReview) {

    static AllocationBasis from(Item item, PricingLineResult line, PoolSchedule policy, BigDecimal billed,
                                BigDecimal unitFloor, BigDecimal unitCost) {
        var evidence = line.getPool();
        if (evidence == null || !item.pool().lineId().equals(evidence.lineId())
                || !item.sku().equals(line.getProductExternalId()) || item.quantity() != line.getQuantity()
                || line.getFinalPrice().signum() < 0) {
            throw invalid("Invalid priced period");
        }
        var contract = line.getContractedPrice();
        var terms = contract == null ? null : policy.terms().get(contract.contractedPriceId());
        boolean review = contract != null && (contract.applicationMode() == null || terms == null);
        String exclusion = null;
        if (item.eligibility() != Eligibility.ELIGIBLE) {
            exclusion = item.eligibility().name();
        } else if (contract != null && (contract.applicationMode() != ContractedPriceApplicationMode.BASE
                || !contract.allowedAdjustments().contains("DEAL_DISCOUNT")
                || terms == null || terms.mode() != PoolSchedule.Mode.BASE || !terms.allowed().contains("DEAL_DISCOUNT"))) {
            exclusion = "CONTRACT_PROTECTED";
        } else if (evidence.reasons().contains("INCOMPATIBLE_UNIT") || evidence.reasons().contains("QUALIFIER_ONLY")) {
            exclusion = "INELIGIBLE";
        }
        BigDecimal units = BigDecimal.valueOf(item.quantity());
        BigDecimal list = line.getListPrice().multiply(units);
        BigDecimal base = contract == null ? list : contract.unitPrice().multiply(units);
        return new AllocationBasis(item, evidence, list, base, line.getFinalPrice(), billed,
                unitFloor == null ? BigDecimal.ZERO : unitFloor.multiply(units), unitCost.multiply(units), exclusion, review);
    }

    CommercialSplit.Weight weight(PoolSchedule policy) {
        // Both the actual economics and the quoted minor-unit amount must clear every floor.
        BigDecimal net = extended.min(billed);
        BigDecimal capacity = net.subtract(bookFloor.max(BigDecimal.ZERO)).setScale(billed.scale(), RoundingMode.FLOOR);
        if (policy.minimumMargin() != null) {
            BigDecimal factor = BigDecimal.ONE.subtract(policy.minimumMargin());
            capacity = capacity.min(net.multiply(factor).subtract(cost).divide(factor, billed.scale(), RoundingMode.FLOOR));
        }
        if (capacity.signum() < 0) throw invalid("Period already below its absolute floor");
        return new CommercialSplit.Weight(extended, billed, exclusion == null ? capacity : BigDecimal.ZERO);
    }

    Share share(BigDecimal discount, PoolSchedule policy, Set<String> routes) {
        BigDecimal net = extended.subtract(discount);
        BigDecimal quoted = billed.subtract(discount);
        BigDecimal check = net.min(quoted);
        if (discount.signum() < 0 || (exclusion != null && discount.signum() != 0)
                || check.compareTo(bookFloor) < 0 || below(check, policy.minimumMargin())) {
            throw invalid("Period failed post-allocation checks");
        }
        List<String> reasons = new ArrayList<>();
        if (exclusion != null) reasons.add(exclusion);
        if (agreementReview) {
            reasons.add("AGREEMENT_REVIEW");
            routes.add("DEAL_DESK");
        }
        // A zero net has no margin fraction for the approval rule to evaluate.
        if (check.signum() == 0) {
            reasons.add("MARGIN_NOT_APPLICABLE");
            routes.add("DEAL_DESK");
        }
        if (below(check, policy.guidanceMargin())) {
            reasons.add("MARGIN_GUIDANCE_BREACH");
            routes.add("DEAL_DESK");
        }
        if (policy.ceiling() != null && list.signum() > 0
                && list.subtract(check).compareTo(list.multiply(policy.ceiling())) > 0) {
            reasons.add("DISCOUNT_CEILING");
            routes.add("DEAL_DESK");
        }
        if (list.signum() <= 0) reasons.add("EROSION_NOT_APPLICABLE");
        if (base.signum() <= 0) reasons.add("DISCRETIONARY_NOT_APPLICABLE");
        return new Share(item.lineId(), item.pool().start(), discount, quoted,
                reduction(list, net), reduction(base, net), List.copyOf(reasons), evidence);
    }

    private boolean below(BigDecimal net, BigDecimal margin) {
        return margin != null && (net.signum() <= 0 || net.multiply(BigDecimal.ONE.subtract(margin)).compareTo(cost) < 0);
    }

    private static BigDecimal reduction(BigDecimal denominator, BigDecimal net) {
        return denominator.signum() <= 0 ? null : denominator.subtract(net).divide(denominator, 10, RoundingMode.HALF_UP);
    }
}
