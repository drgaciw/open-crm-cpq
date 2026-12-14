package com.opencrm.pricing.allocation;

import com.opencrm.pricing.allocation.CommercialSplit.Weight;
import com.opencrm.pricing.allocation.DealAllocation.Request;
import com.opencrm.pricing.currency.CurrencyRounding;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class CommercialSplitTest {
    @Test
    void t26_jpyAndKwdResidualsUseTheQuoteMinorUnit() {
        var equal = Collections.nCopies(3, new Weight(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
        var request = new Request("Q", "v1", BigDecimal.TEN, null);
        assertThat(CommercialSplit.calculate(request, equal, CurrencyRounding.fractionDigitsOf("JPY")).discounts())
                .containsExactly(BigDecimal.valueOf(4), BigDecimal.valueOf(3), BigDecimal.valueOf(3));
        assertThat(CommercialSplit.calculate(request, equal, CurrencyRounding.fractionDigitsOf("KWD")).discounts())
                .containsExactly(new BigDecimal("3.334"), new BigDecimal("3.333"), new BigDecimal("3.333"));
    }

    @Test
    void t27_reproducibleCappedSplitsAlwaysReconcileOrReturnNoDiscount() {
        var random = new Random(1059);
        for (int run = 0; run < 500; run++) {
            var weights = new ArrayList<Weight>();
            int capacity = 0;
            for (int n = 0; n < 12; n++) {
                int cents = random.nextInt(1, 10000);
                int limit = random.nextInt(cents + 1);
                capacity += limit;
                BigDecimal billed = BigDecimal.valueOf(cents, 2);
                weights.add(new Weight(billed.add(BigDecimal.valueOf(random.nextInt(50), 4)),
                        billed, BigDecimal.valueOf(limit, 2)));
            }
            int want = random.nextInt(1, capacity + 1000);
            var split = CommercialSplit.calculate(new Request("Q", "v1", BigDecimal.valueOf(want, 2), null), weights, 2);
            assertThat(split.shortfall()).isEqualTo(BigDecimal.valueOf(Math.max(0, want - capacity), 2));
            assertThat(split.discounts().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualTo(BigDecimal.valueOf(want > capacity ? 0 : want, 2));
            for (int i = 0; i < weights.size(); i++) {
                assertThat(split.discounts().get(i)).isBetween(BigDecimal.ZERO, weights.get(i).capacity());
            }
        }
    }
}
