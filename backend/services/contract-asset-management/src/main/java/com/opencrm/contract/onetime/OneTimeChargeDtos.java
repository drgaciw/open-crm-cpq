package com.opencrm.contract.onetime;

import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.ChargeType;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DRG-572 DTOs for one-time &amp; retroactive charge line validation and read-only versioned billing
 * field contract ({@code outboundDispatchEnabled=false}; ZERO outbound billing receiver/outbox/Kafka/saga).
 */
public final class OneTimeChargeDtos {

    private OneTimeChargeDtos() {
    }

    public record ValidateOneTimeChargeRequest(
            String chargeType,
            ActionCode actionCode,
            LocalDate contractEffectiveDate,
            LocalDate effectiveDate,
            LocalDate servicePeriodStart,
            LocalDate servicePeriodEnd,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal netAmount,
            String currencyCode,
            String taxCode,
            String productExternalId
    ) {
    }

    public record BillingChargeFieldContractDto(
            String contractVersion,
            boolean outboundDispatchEnabled,
            ChargeType chargeType,
            ActionCode actionCode,
            LocalDate effectiveDate,
            LocalDate servicePeriodStart,
            LocalDate servicePeriodEnd,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal netAmount,
            String currencyCode,
            String taxCode,
            String productExternalId,
            boolean retroactiveServicePeriod
    ) {
        public static final String VERSION_1_0 = "1.0";
    }
}
