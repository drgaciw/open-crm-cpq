package com.opencrm.order.saga;

import com.opencrm.order.saga.config.SagaProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-505 / ADR-027 D-03: verifies bounded exponential backoff and optional symmetric jitter clamping in
 * {@link SagaProperties}.
 */
@DisplayName("DRG-505: SagaProperties exponential backoff and ADR-027 D-03 jitter bounds")
class SagaPropertiesTest {

    @Test
    @DisplayName("default jitter factor is 0.0 and backoff is strictly deterministic")
    void defaultJitterIsZeroAndDeterministic() {
        SagaProperties props = new SagaProperties();
        props.setInitialBackoff(Duration.ofSeconds(10));
        props.setBackoffMultiplier(2.0);
        props.setMaxBackoff(Duration.ofSeconds(60));

        assertThat(props.getBackoffJitterFactor()).isEqualTo(0.0);
        assertThat(props.backoffForAttempt(1)).isEqualTo(Duration.ZERO);
        assertThat(props.backoffForAttempt(2)).isEqualTo(Duration.ofSeconds(10));
        assertThat(props.backoffForAttempt(3)).isEqualTo(Duration.ofSeconds(20));
        assertThat(props.backoffForAttempt(4)).isEqualTo(Duration.ofSeconds(40));
        assertThat(props.backoffForAttempt(5)).isEqualTo(Duration.ofSeconds(60));

        // Even with extreme random draws, jitter=0.0 produces exact deterministic durations
        assertThat(props.backoffForAttempt(2, () -> 0.0)).isEqualTo(Duration.ofSeconds(10));
        assertThat(props.backoffForAttempt(2, () -> 1.0)).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    @DisplayName("jitter=0.25 with boundary draws 0.0 / 0.5 / 1.0 produces exact lower, mid, and upper bounded durations")
    void jitterQuarterProducesExactBoundedDurations() {
        SagaProperties props = new SagaProperties();
        props.setInitialBackoff(Duration.ofSeconds(10));
        props.setBackoffMultiplier(2.0);
        props.setMaxBackoff(Duration.ofSeconds(60));
        props.setBackoffJitterFactor(0.25);

        // Attempt 2: base = 10_000 ms -> [7_500, 10_000, 12_500]
        assertThat(props.backoffForAttempt(2, () -> 0.0)).isEqualTo(Duration.ofMillis(7_500));
        assertThat(props.backoffForAttempt(2, () -> 0.5)).isEqualTo(Duration.ofMillis(10_000));
        assertThat(props.backoffForAttempt(2, () -> 1.0)).isEqualTo(Duration.ofMillis(12_500));

        // Attempt 3: base = 20_000 ms -> [15_000, 20_000, 25_000]
        assertThat(props.backoffForAttempt(3, () -> 0.0)).isEqualTo(Duration.ofMillis(15_000));
        assertThat(props.backoffForAttempt(3, () -> 0.5)).isEqualTo(Duration.ofMillis(20_000));
        assertThat(props.backoffForAttempt(3, () -> 1.0)).isEqualTo(Duration.ofMillis(25_000));

        // Attempt 5: base capped at 60_000 ms -> upper draw must NOT exceed maxBackoff (60_000 ms)
        assertThat(props.backoffForAttempt(5, () -> 0.0)).isEqualTo(Duration.ofMillis(45_000));
        assertThat(props.backoffForAttempt(5, () -> 0.5)).isEqualTo(Duration.ofMillis(60_000));
        assertThat(props.backoffForAttempt(5, () -> 1.0)).isEqualTo(Duration.ofMillis(60_000));
    }

    @Test
    @DisplayName("invalid jitter values (< 0, > 1, NaN) clamp safely to [0.0, 1.0] and never produce negative or > maxBackoff durations")
    void invalidJitterValuesClampSafely() {
        SagaProperties props = new SagaProperties();
        props.setInitialBackoff(Duration.ofSeconds(10));
        props.setBackoffMultiplier(2.0);
        props.setMaxBackoff(Duration.ofSeconds(15));

        props.setBackoffJitterFactor(-0.5);
        assertThat(props.getBackoffJitterFactor()).isEqualTo(0.0);
        assertThat(props.backoffForAttempt(2, () -> 0.0)).isEqualTo(Duration.ofSeconds(10));

        props.setBackoffJitterFactor(Double.NaN);
        assertThat(props.getBackoffJitterFactor()).isEqualTo(0.0);
        assertThat(props.backoffForAttempt(2, () -> 1.0)).isEqualTo(Duration.ofSeconds(10));

        props.setBackoffJitterFactor(2.5);
        assertThat(props.getBackoffJitterFactor()).isEqualTo(1.0);
        assertThat(props.backoffForAttempt(2, () -> 0.0)).isEqualTo(Duration.ZERO);
        assertThat(props.backoffForAttempt(2, () -> 0.5)).isEqualTo(Duration.ofSeconds(10));
        assertThat(props.backoffForAttempt(2, () -> 1.0)).isEqualTo(Duration.ofSeconds(15));
    }

    @Test
    @DisplayName("1-arg backoffForAttempt with jitter enabled always stays within symmetric bounds and [0, maxBackoff]")
    void liveRandomJitterStaysWithinBounds() {
        SagaProperties props = new SagaProperties();
        props.setInitialBackoff(Duration.ofSeconds(10));
        props.setBackoffMultiplier(2.0);
        props.setMaxBackoff(Duration.ofSeconds(12));
        props.setBackoffJitterFactor(0.25);

        for (int i = 0; i < 100; i++) {
            Duration d = props.backoffForAttempt(2);
            assertThat(d).isBetween(Duration.ofMillis(7_500), Duration.ofSeconds(12));
        }
    }

    @Test
    @DisplayName("DRG-507: stuckAlertAfter defaults to 15 minutes and falls back safely on null or negative durations")
    void stuckAlertAfterDefaultsToFifteenMinutes() {
        SagaProperties props = new SagaProperties();
        assertThat(props.getStuckAlertAfter()).isEqualTo(Duration.ofMinutes(15));
        assertThat(props.effectiveStuckAlertAfter()).isEqualTo(Duration.ofMinutes(15));

        props.setStuckAlertAfter(Duration.ofMinutes(5));
        assertThat(props.effectiveStuckAlertAfter()).isEqualTo(Duration.ofMinutes(5));

        props.setStuckAlertAfter(null);
        assertThat(props.effectiveStuckAlertAfter()).isEqualTo(Duration.ofMinutes(15));

        props.setStuckAlertAfter(Duration.ofSeconds(-1));
        assertThat(props.effectiveStuckAlertAfter()).isEqualTo(Duration.ofMinutes(15));
    }
}
