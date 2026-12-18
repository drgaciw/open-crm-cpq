package com.opencrm.contract.documents;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.ApplyTargetType;
import com.opencrm.contract.domain.documents.BusinessCategory;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.domain.documents.PolicySlot;
import com.opencrm.contract.domain.documents.PriceAsOf;
import com.opencrm.contract.domain.documents.QuantitySemantics;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record LineCommand(
        UUID changeLineRef,
        ActionCode action,
        BusinessCategory category,
        ApplyTargetType targetType,
        UUID targetSubscriptionId,
        String sourceAcceptedLineUuid,
        QuantitySemantics semantics,
        BigDecimal startQty,
        BigDecimal deltaQty,
        BigDecimal endQty,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        ChargeType chargeType,
        PriceAsOf priceAsOf,
        PolicySlot policySlot,
        int applicationUnitNo,
        long observedCommercialRevision) {
}

