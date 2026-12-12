package com.opencrm.contract.commitment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Immutable CAM evidence and the corresponding outbound BC-10 contract, stored together. */
public record Settlement(UUID id, UUID tenant, String actor, ClosePeriod input,
                         MinimumSpend.Result result, SettlementReadyV1 event) {
    /** Billing deduplicates by eventId (= settlement id), posting only signed deltas in revision order.
     * Payment applies to already billed charges; it is not a discount or a second minimum debit. */
    public record SettlementReadyV1(UUID eventId, UUID tenant, String agreementId, int agreementVersion,
                                    LocalDate start, LocalDate end, int revision, UUID supersedes,
                                    String currency, BigDecimal debitDelta, BigDecimal paymentDelta,
                                    BigDecimal priceReductionDelta) {}
}
