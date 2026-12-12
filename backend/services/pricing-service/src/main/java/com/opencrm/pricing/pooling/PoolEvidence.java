package com.opencrm.pricing.pooling;

import com.opencrm.pricing.procedure.PriceElement;

import java.math.BigDecimal;
import java.util.List;

/** Seller-visible facts; no contract references, cost components or cross-quote data. Rates are fractions. */
public record PoolEvidence(String lineId, String version, PoolSchedule.Scope scope, String procedureKey,
                           int procedureVersion, String rulesVersion, String bookVersion, String inputHash, String source,
                           List<String> reasons, String unit, List<String> members, BigDecimal normalizedQuantity,
                           String tierId, BigDecimal adjustment, BigDecimal erosion, BigDecimal discretionary,
                           List<PriceElement> elements) {
}
