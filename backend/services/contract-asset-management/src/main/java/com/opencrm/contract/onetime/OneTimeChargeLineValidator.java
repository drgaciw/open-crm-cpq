package com.opencrm.contract.onetime;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.onetime.OneTimeChargeDtos.BillingChargeFieldContractDto;
import com.opencrm.contract.onetime.OneTimeChargeDtos.ValidateOneTimeChargeRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Locale;

/**
 * DRG-572 validator for one-time and retroactive charge lines.
 *
 * <ul>
 *   <li>Closed {@link ChargeType} ({@code RECURRING}, {@code ONE_TIME}, {@code USAGE}); rejects unknown or
 *       {@code CREDIT} with HTTP 422 {@code INVALID_CHARGE_TYPE}.</li>
 *   <li>Paired {@code servicePeriodStart}/{@code servicePeriodEnd} (both null or both set with
 *       {@code end >= start}), else HTTP 422 {@code INVALID_SERVICE_PERIOD}.</li>
 *   <li>Early service period ({@code servicePeriodStart < effectiveDate}) allowed ONLY for {@code ONE_TIME},
 *       else HTTP 422 {@code EARLY_SERVICE_PERIOD_ONLY_FOR_ONE_TIME}.</li>
 *   <li>Per-line {@code effectiveDate} falls back to {@code contractEffectiveDate} when omitted.</li>
 *   <li>Negative {@code ONE_TIME} charges / credit-line behavior refused with HTTP 422
 *       {@code NEGATIVE_ONE_TIME_FORBIDDEN} (A7).</li>
 * </ul>
 */
@Component
public class OneTimeChargeLineValidator {

    public static final String INVALID_CHARGE_TYPE = "INVALID_CHARGE_TYPE";
    public static final String INVALID_SERVICE_PERIOD = "INVALID_SERVICE_PERIOD";
    public static final String EARLY_SERVICE_PERIOD_ONLY_FOR_ONE_TIME = "EARLY_SERVICE_PERIOD_ONLY_FOR_ONE_TIME";
    public static final String NEGATIVE_ONE_TIME_FORBIDDEN = "NEGATIVE_ONE_TIME_FORBIDDEN";
    public static final String EFFECTIVE_DATE_REQUIRED = "EFFECTIVE_DATE_REQUIRED";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    public BillingChargeFieldContractDto validateAndProject(ValidateOneTimeChargeRequest request) {
        if (request == null) {
            throw new BusinessException("Validation request is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        ChargeType chargeType = parseClosedChargeType(request.chargeType());
        LocalDate effectiveDate = request.effectiveDate() != null
                ? request.effectiveDate()
                : request.contractEffectiveDate();
        if (effectiveDate == null) {
            throw new BusinessException("effectiveDate or contractEffectiveDate is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, EFFECTIVE_DATE_REQUIRED);
        }

        LocalDate periodStart = request.servicePeriodStart();
        LocalDate periodEnd = request.servicePeriodEnd();
        if ((periodStart == null) != (periodEnd == null)) {
            throw new BusinessException("servicePeriodStart and servicePeriodEnd must both be set or both be null",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_SERVICE_PERIOD);
        }
        if (periodStart != null && periodEnd != null && periodEnd.isBefore(periodStart)) {
            throw new BusinessException("servicePeriodEnd must be on or after servicePeriodStart",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_SERVICE_PERIOD);
        }

        boolean retroactive = periodStart != null && periodStart.isBefore(effectiveDate);
        if (retroactive && chargeType != ChargeType.ONE_TIME) {
            throw new BusinessException(
                    "Early service period (servicePeriodStart < effectiveDate) is permitted only for ONE_TIME charges",
                    HttpStatus.UNPROCESSABLE_CONTENT, EARLY_SERVICE_PERIOD_ONLY_FOR_ONE_TIME);
        }

        if (request.productExternalId() == null || request.productExternalId().isBlank()) {
            throw new BusinessException("productExternalId is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        String currencyCode = request.currencyCode() == null ? "" : request.currencyCode().trim().toUpperCase(Locale.ROOT);
        if (currencyCode.length() != 3) {
            throw new BusinessException("currencyCode must be a 3-letter ISO code",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        BigDecimal quantity = request.quantity() != null ? request.quantity().setScale(4, RoundingMode.HALF_UP) : BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);
        BigDecimal unitPrice = request.unitPrice() != null ? request.unitPrice().setScale(4, RoundingMode.HALF_UP) : null;
        BigDecimal netAmount = request.netAmount() != null
                ? request.netAmount().setScale(4, RoundingMode.HALF_UP)
                : (unitPrice != null ? quantity.multiply(unitPrice).setScale(4, RoundingMode.HALF_UP) : null);

        if (chargeType == ChargeType.ONE_TIME) {
            if (quantity.signum() < 0
                    || (unitPrice != null && unitPrice.signum() < 0)
                    || (netAmount != null && netAmount.signum() < 0)) {
                throw new BusinessException(
                        "Negative ONE_TIME charge or credit-line representation is forbidden (DRG-572 A7)",
                        HttpStatus.UNPROCESSABLE_CONTENT, NEGATIVE_ONE_TIME_FORBIDDEN);
            }
        }

        ActionCode action = request.actionCode() != null ? request.actionCode() : ActionCode.ADD;
        String taxCode = request.taxCode() != null && !request.taxCode().isBlank() ? request.taxCode().trim() : null;

        return new BillingChargeFieldContractDto(
                BillingChargeFieldContractDto.VERSION_1_0,
                false,  // OQ-572-6: strictly read-only contract; zero outbound dispatch
                chargeType,
                action,
                effectiveDate,
                periodStart,
                periodEnd,
                quantity,
                unitPrice,
                netAmount,
                currencyCode,
                taxCode,
                request.productExternalId().trim(),
                retroactive
        );
    }

    private static ChargeType parseClosedChargeType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException("chargeType is required (RECURRING, ONE_TIME, or USAGE)",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_CHARGE_TYPE);
        }
        try {
            return ChargeType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    "Invalid chargeType '" + raw + "'; allowed values are RECURRING, ONE_TIME, USAGE",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_CHARGE_TYPE);
        }
    }
}
