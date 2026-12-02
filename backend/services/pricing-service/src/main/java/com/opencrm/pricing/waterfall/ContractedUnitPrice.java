package com.opencrm.pricing.waterfall;

import java.math.BigDecimal;

/** The account's negotiated unit price that a line was priced from, and the record it came from (DRG-436). */
public record ContractedUnitPrice(BigDecimal unitPrice, String contractedPriceId) {
}
