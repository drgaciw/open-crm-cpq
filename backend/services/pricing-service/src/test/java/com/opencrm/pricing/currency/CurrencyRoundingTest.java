package com.opencrm.pricing.currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

class CurrencyRoundingTest {

    private final CurrencyRounding rounding = new CurrencyRounding(new CurrencyRoundingProperties());

    @Test
    @ResourceLock(Resources.LOCALE)
    void currencyCodesAreIndependentOfServerLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(rounding.round(new BigDecimal("1.005"), "inr")).isEqualTo(new BigDecimal("1.01"));
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void fractionDigitsFollowIso4217() {
        assertThat(rounding.fractionDigits("JPY")).isZero();
        assertThat(rounding.fractionDigits("USD")).isEqualTo(2);
        assertThat(rounding.fractionDigits("kwd")).isEqualTo(3);
    }

    @Test
    void defaultModeIsHalfUp() {
        assertThat(new CurrencyRoundingProperties().getRoundingMode()).isEqualTo(RoundingMode.HALF_UP);
        assertThat(rounding.mode()).isEqualTo(RoundingMode.HALF_UP);
    }

    @Test
    void jpyRoundsToWholeUnits() {
        assertThat(rounding.round(new BigDecimal("100.5"), "JPY")).isEqualByComparingTo("101");
        assertThat(rounding.round(new BigDecimal("100.49"), "JPY")).isEqualByComparingTo("100");
        assertThat(rounding.round(new BigDecimal("100.5"), "JPY").scale()).isZero();
    }

    @Test
    void usdHalfUpBoundary() {
        assertThat(rounding.round(new BigDecimal("1.005"), "USD")).isEqualByComparingTo("1.01");
        assertThat(rounding.round(new BigDecimal("1.004"), "USD")).isEqualByComparingTo("1.00");
        assertThat(rounding.round(new BigDecimal("-1.005"), "USD")).isEqualByComparingTo("-1.01");
        assertThat(rounding.round(new BigDecimal("2"), "USD").scale()).isEqualTo(2);
    }

    @Test
    void kwdHalfUpBoundary() {
        assertThat(rounding.round(new BigDecimal("1.0005"), "KWD")).isEqualByComparingTo("1.001");
        assertThat(rounding.round(new BigDecimal("1.0004"), "KWD")).isEqualByComparingTo("1.000");
    }

    @Test
    void overriddenModeIsHonoured() {
        CurrencyRounding bankers = new CurrencyRounding(RoundingMode.HALF_EVEN);
        assertThat(bankers.round(new BigDecimal("1.005"), "USD")).isEqualByComparingTo("1.00");
        assertThat(bankers.round(new BigDecimal("1.015"), "USD")).isEqualByComparingTo("1.02");
        CurrencyRoundingProperties props = new CurrencyRoundingProperties();
        props.setRoundingMode(RoundingMode.DOWN);
        assertThat(new CurrencyRounding(props).round(new BigDecimal("1.999"), "USD")).isEqualByComparingTo("1.99");
    }

    @Test
    void staticFunctionIsPure() {
        assertThat(CurrencyRounding.round(new BigDecimal("0.125"), "USD", RoundingMode.HALF_UP))
                .isEqualByComparingTo("0.13");
    }

    @Test
    void rejectsBadInput() {
        assertThatThrownBy(() -> rounding.round(BigDecimal.ONE, "ZZZ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rounding.round(BigDecimal.ONE, "XXX")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rounding.round(BigDecimal.ONE, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rounding.round(null, "USD")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CurrencyRounding(RoundingMode.UNNECESSARY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void drg1028AcFx1AndAcFx2WorkedRoundingExamples() {
        // AC-FX-1: 19.99 * 151.25000000 = 3023.4875 -> JPY 3023
        assertThat(rounding.round(new BigDecimal("3023.4875"), "JPY")).isEqualTo(new BigDecimal("3023"));
        // AC-FX-2: KWD 12.3456 -> 12.346 (scale 3 HALF_UP); JPY 0.5 -> 1 (scale 0 HALF_UP)
        assertThat(rounding.round(new BigDecimal("12.3456"), "KWD")).isEqualTo(new BigDecimal("12.346"));
        assertThat(rounding.round(new BigDecimal("12.3456"), "KWD").scale()).isEqualTo(3);
        assertThat(rounding.round(new BigDecimal("0.5"), "JPY")).isEqualTo(new BigDecimal("1"));
        assertThat(rounding.round(new BigDecimal("0.5"), "JPY").scale()).isZero();
    }
}
