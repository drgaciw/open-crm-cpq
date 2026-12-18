package com.opencrm.pricing.currency;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** DRG-1028. An explicit conversion preview. Ordinary quote pricing never initiates FX. */
@Service
@RequiredArgsConstructor
public class CurrencyConversionService {

    private final CurrencyRateService rates;
    private final CurrencyRounding rounding;
    private final Optional<CurrencyConversionPolicy> policy;

    public record Request(
            @NotNull @Pattern(regexp = "[A-Z]{3}") String fromCurrency,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String toCurrency,
            @NotNull LocalDate asOf,
            @NotNull @DecimalMin("0") @Digits(integer = 19, fraction = 6) BigDecimal amount) {}

    public record RatePin(long rateId, LocalDate effectiveDate, String direction, long rateVersion,
                          BigDecimal rate, LocalDate asOf, long rateAgeDays) {}

    public record Result(BigDecimal amount, String currency, String classification, RatePin pin) {}

    public Result convert(Request request) {
        CurrencyConversionPolicy authorizer = policy.orElseThrow(CurrencyConversionService::denied);
        if (request.fromCurrency().equals(request.toCurrency())) {
            throw new BusinessException("From and to currency must differ", "CURRENCY_RATE_SAME_CURRENCY");
        }
        CurrencyRateDto rate;
        try {
            rate = rates.getRate(request.fromCurrency(), request.toCurrency(), request.asOf());
        } catch (ResourceNotFoundException absent) {
            // GET keeps its 404 contract. A required calculation cannot proceed without a covering rate.
            throw new BusinessException("ABSENT_COVERING_RATE", HttpStatus.UNPROCESSABLE_CONTENT, "FX_RATE_NOT_FOUND");
        }
        if (rate.getId() == null || rate.getVersion() == null) {
            throw new BusinessException("Rate identity is incomplete", HttpStatus.UNPROCESSABLE_CONTENT,
                    "FX_RATE_UNPINNABLE");
        }
        RatePin pin = new RatePin(rate.getId(), rate.getEffectiveFrom(),
                rate.getFromCurrency() + "->" + rate.getToCurrency(), rate.getVersion(), rate.getRate(),
                request.asOf(), ChronoUnit.DAYS.between(rate.getEffectiveFrom(), request.asOf()));
        String classification = switch (authorizer.evaluate(request, pin)) {
            case ALLOW -> "IN_WINDOW_RATE";
            case ALLOW_AGED -> "AGED_IN_WINDOW_RATE";
            case REJECT_AGED -> throw new BusinessException("Policy rejected the aged in-window rate",
                    HttpStatus.UNPROCESSABLE_CONTENT, "AGED_IN_WINDOW_RATE");
            case DENY -> throw denied();
            case null -> throw denied();
        };
        BigDecimal amount = rounding.round(request.amount().multiply(pin.rate()), rate.getToCurrency());
        return new Result(amount, rate.getToCurrency(), classification, pin);
    }

    private static BusinessException denied() {
        return new BusinessException("FX conversion is not authorized", HttpStatus.FORBIDDEN, "FX_NOT_AUTHORIZED");
    }
}
