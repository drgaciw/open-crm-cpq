package com.opencrm.pricing.pooling;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable per-call prices. Mutable rule facts may add annotations but cannot replace the released economics. */
public record PoolPlan(Map<String, ContractedUnitPrice> contracts, List<Price> prices) {
    private static final Set<String> REVIEW = Set.of("AGREEMENT_REVIEW", "DISCOUNT_CEILING",
            "MARGIN_COST_MISSING", "MARGIN_GUIDANCE_BREACH");

    public record Price(String sku, int quantity, BigDecimal list, BigDecimal base, BigDecimal net,
                        PoolEvidence evidence) {}

    public void apply(List<PricingLineResult> lines) {
        for (int i = 0; i < prices.size(); i++) {
            Price price = prices.get(i);
            PricingLineResult line = lines.get(i);
            if (!price.sku().equals(line.getProductExternalId()) || !Integer.valueOf(price.quantity()).equals(line.getQuantity())
                    || line.getPricedPeriods() != null) {
                throw new BusinessException("Rule changed a pinned pool line", "POOL_LINE_CHANGED");
            }
            line.setListPrice(price.list());
            BigDecimal units = BigDecimal.valueOf(price.quantity());
            line.setUnitPrice(price.net());
            line.setFinalPrice(price.net().multiply(units));
            line.setDiscountAmount(price.base().subtract(price.net()).multiply(units));
            line.setDiscountRate(price.evidence().discretionary() == null ? BigDecimal.ZERO : price.evidence().discretionary());
            line.setSurchargeAmount(BigDecimal.ZERO);
            line.setPool(price.evidence());
        }
    }

    public void govern(PricingResult result) {
        for (Price price : prices) {
            for (String reason : price.evidence().reasons()) {
                if (!REVIEW.contains(reason)) continue;
                result.setApprovalState("PENDING");
                if (result.getApprovalTier() == null || "MANAGER".equals(result.getApprovalTier())) {
                    result.setApprovalTier("DEAL_DESK");
                }
                if (!result.getExplanationCodes().contains(reason)) result.getExplanationCodes().add(reason);
            }
        }
    }
}
