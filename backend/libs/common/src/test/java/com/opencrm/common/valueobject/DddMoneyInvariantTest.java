package com.opencrm.common.valueobject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Random;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DddMoneyInvariantTest {
    @ParameterizedTest
    @ValueSource(strings = {"USD", "EUR", "GBP"})
    void roundedOperandsPreserveValueAndCurrency(String code) {
        var random = new Random(481);
        for (int i = 0; i < 256; i++) {
            var amount = BigDecimal.valueOf(random.nextInt(), 3);
            var a = Money.of(amount, code);
            var b = Money.of(BigDecimal.valueOf(random.nextInt(), 2), code);
            var expected = amount.setScale(2, RoundingMode.HALF_UP);
            assertThat(a.add(b).getAmount()).isEqualByComparingTo(expected.add(b.getAmount()));
            assertThat(a.add(b).subtract(b)).isEqualTo(a);
            assertThat(a.add(a.negate())).isEqualTo(Money.zero(code));
            assertThat(a.getAmount()).isEqualTo(expected);
        }
        var foreign = Money.zero("CAD");
        var local = Money.zero(code);
        assertThatIllegalArgumentException().isThrownBy(() -> local.add(foreign));
        assertThatIllegalArgumentException().isThrownBy(() -> local.subtract(foreign));
        assertThatIllegalArgumentException().isThrownBy(() -> local.compareTo(foreign));
    }
}
