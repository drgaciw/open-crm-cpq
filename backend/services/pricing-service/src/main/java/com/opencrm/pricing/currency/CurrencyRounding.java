package com.opencrm.pricing.currency;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Per-currency rounding using ISO 4217 minor units ({@link Currency#getDefaultFractionDigits()}):
 * JPY 0, USD 2, KWD 3. Rounding mode defaults to HALF_UP and is configurable.
 */
@Component
public class CurrencyRounding {

    private final RoundingMode mode;

    @Autowired
    public CurrencyRounding(CurrencyRoundingProperties properties) {
        this(properties.getRoundingMode());
    }

    public CurrencyRounding(RoundingMode mode) {
        if (mode == null || mode == RoundingMode.UNNECESSARY) {
            throw new IllegalArgumentException("Rounding mode must be a real rounding mode");
        }
        this.mode = mode;
    }

    public RoundingMode mode() {
        return mode;
    }

    public int fractionDigits(String currencyCode) {
        return fractionDigitsOf(currencyCode);
    }

    public BigDecimal round(BigDecimal amount, String currencyCode) {
        return round(amount, currencyCode, mode);
    }

    public static int fractionDigitsOf(String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            throw new IllegalArgumentException("Currency code is required");
        }
        Currency currency;
        try {
            currency = Currency.getInstance(currencyCode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unknown ISO 4217 currency code: " + currencyCode, ex);
        }
        int digits = currency.getDefaultFractionDigits();
        if (digits < 0) {
            throw new IllegalArgumentException("Currency has no minor unit: " + currencyCode);
        }
        return digits;
    }

    public static BigDecimal round(BigDecimal amount, String currencyCode, RoundingMode mode) {
        if (amount == null) {
            throw new IllegalArgumentException("Amount is required");
        }
        return amount.setScale(fractionDigitsOf(currencyCode), mode);
    }
}
