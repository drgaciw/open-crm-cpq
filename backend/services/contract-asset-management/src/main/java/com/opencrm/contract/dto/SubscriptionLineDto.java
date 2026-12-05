package com.opencrm.contract.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * DRG-469 AC-2. One accepted line of a subscription, read from stored rate periods.
 * {@code contractLineId} is the canonical {@code contract_lines.id} (DRG-665) when a row exists
 * for the subscription's tenant and accepted line; otherwise null. It is never synthesized.
 * {@code quantity} is the stored contract line quantity when that row exists; otherwise the
 * rate-period quantity when every non-retired period of the line has the same one; otherwise null
 * (quantities vary by period, see the ramp schedule).
 */
public record SubscriptionLineDto(String acceptedLineUuid, UUID contractLineId, String productExternalId,
                                  String productName, BigDecimal quantity, String billingFrequency) {
}
