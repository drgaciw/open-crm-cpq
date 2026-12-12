package com.opencrm.crm.fact;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FactScoreCalculatorTest {

    @Test
    void oneWeightIsItself() {
        assertThat(FactScoreCalculator.score(List.of(new BigDecimal("0.95"))))
                .isEqualByComparingTo("0.9500");
    }

    @Test
    void independentWeightsCombineAsOneMinusTheProductOfComplements() {
        assertThat(FactScoreCalculator.score(List.of(new BigDecimal("0.80"), new BigDecimal("0.40"))))
                .isEqualByComparingTo("0.8800");
        assertThat(FactScoreCalculator.score(List.of(new BigDecimal("0.80"), new BigDecimal("0.80"))))
                .isEqualByComparingTo("0.9600");
    }

    @Test
    void scoreIsCappedAtNinetyNineHundredths() {
        assertThat(FactScoreCalculator.score(List.of(
                new BigDecimal("0.90"),
                new BigDecimal("0.90"),
                new BigDecimal("0.90"))))
                .isEqualByComparingTo("0.9900");
    }

    @Test
    void emptyOrOutOfRangeWeightsAreRejected() {
        assertThatThrownBy(() -> FactScoreCalculator.score(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FactScoreCalculator.score(List.of(new BigDecimal("1.01"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FactScoreCalculator.score(List.of(new BigDecimal("-0.01"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a41RepeatedPrimaryObservationIsCountedOnceBeforeIndependentCombination() {
        // Two sites repeating the same primary observation (0.70 each) stay at 0.7000, NOT 0.9100
        BigDecimal repeated = FactScoreCalculator.scoreDeduplicated(List.of(
                new FactScoreCalculator.WeightedObservation("sec-10k-2026", new BigDecimal("0.70")),
                new FactScoreCalculator.WeightedObservation("SEC-10K-2026", new BigDecimal("0.70"))
        ));
        assertThat(repeated).isEqualByComparingTo("0.7000");

        // Adding a third independent source (0.60) yields 1 - (1 - 0.70)*(1 - 0.60) = 0.8800
        BigDecimal withIndependent = FactScoreCalculator.scoreDeduplicated(List.of(
                new FactScoreCalculator.WeightedObservation("sec-10k-2026", new BigDecimal("0.70")),
                new FactScoreCalculator.WeightedObservation("sec-10k-2026", new BigDecimal("0.70")),
                new FactScoreCalculator.WeightedObservation("reuters-press-2026", new BigDecimal("0.60"))
        ));
        assertThat(withIndependent).isEqualByComparingTo("0.8800");
    }

    @Test
    void a41DeduplicatedScoreRemainsCappedAtNinetyNineHundredths() {
        BigDecimal capped = FactScoreCalculator.scoreDeduplicated(List.of(
                new FactScoreCalculator.WeightedObservation("src-1", new BigDecimal("0.90")),
                new FactScoreCalculator.WeightedObservation("src-2", new BigDecimal("0.90")),
                new FactScoreCalculator.WeightedObservation("src-3", new BigDecimal("0.90"))
        ));
        assertThat(capped).isEqualByComparingTo("0.9900");
    }
}
