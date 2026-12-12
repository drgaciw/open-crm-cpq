package com.opencrm.contract.commitment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Immutable CAM evidence and the corresponding outbound BC-10 contract, stored together. */
public record Settlement(UUID id, UUID tenant, String actor, Input input,
                         MinimumSpend.Result result, SettlementReadyV1 event) {
    /** Retain the exact inputs used for replay, including the selected statement, not other statements. */
    public record Input(MinimumSpend.Agreement agreement, int revision, UUID supersedes,
                        List<MinimumSpend.Charge> charges, List<MinimumSpend.Credit> newCredits,
                        String billedEvidenceRef) {
        public Input {
            charges = List.copyOf(charges);
            newCredits = List.copyOf(newCredits);
        }
    }

    /** Billing deduplicates by eventId (= settlement id), posting only signed deltas in revision order.
     * Payment applies to already billed charges; it is not a discount or a second minimum debit. */
    public record SettlementReadyV1(UUID eventId, UUID tenant, String agreementId, int agreementVersion,
                                    LocalDate start, LocalDate end, int revision, UUID supersedes,
                                    String currency, BigDecimal debitDelta, BigDecimal paymentDelta,
                                    BigDecimal priceReductionDelta) {}
}
