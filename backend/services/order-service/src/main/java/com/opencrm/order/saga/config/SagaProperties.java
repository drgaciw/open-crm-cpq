package com.opencrm.order.saga.config;

import com.opencrm.order.saga.model.Q2rSagaStep;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * Externalized configuration for Quote-to-Revenue saga orchestration ({@code opencrm.saga.*}, ADR-027 D-03, G03).
 *
 * <p>{@link #enabled} MUST default to {@code false}.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "opencrm.saga")
public class SagaProperties {

    /** Feature flag (G03). Defaults to false; enables Kafka listener and scheduled sweeper only when true. */
    private boolean enabled = false;

    /** Kafka consumer group and inbox namespace for QuoteAccepted ingestion. */
    private String consumerGroup = "order-service-q2r-saga";

    /** Inbox namespace for reply claim-once deduplication (ADR-025 D-03). */
    private String replyInboxNamespace = "order-service-q2r-reply";

    /** Number of retries allowed after attempt 1 before timeout/failure triggers compensation or parking. */
    private int maxRetries = 2;

    /** Initial bounded exponential backoff between retries (ADR-027 D-03). */
    private Duration initialBackoff = Duration.ofSeconds(10);

    /** Multiplier for exponential backoff. */
    private double backoffMultiplier = 2.0;

    /** Maximum backoff cap. */
    private Duration maxBackoff = Duration.ofMinutes(5);

    /**
     * Optional bounded symmetric jitter fraction in {@code [0.0, 1.0]} applied to exponential backoff (ADR-027 D-03).
     * Defaults to {@code 0.0} so unit/CI runs stay deterministic while deployments may enable jitter.
     */
    private double backoffJitterFactor = 0.0;

    /** Fallback deadline if a step has no explicit entry in {@link #stepDeadlines}. */
    private Duration defaultStepDeadline = Duration.ofMinutes(30);

    /** Polling interval for the scheduled deadline sweeper. */
    private Duration sweeperInterval = Duration.ofSeconds(15);

    /** Maximum number of due sagas leased per sweep via {@code FOR UPDATE SKIP LOCKED}. */
    private int sweeperBatchSize = 25;

    /**
     * Inactivity threshold after which a non-terminal saga is flagged as stuck in the observability dashboard
     * (DRG-507 / SAGA-03). Defaults to 15 minutes ({@code opencrm.saga.stuck-alert-after}).
     */
    private Duration stuckAlertAfter = Duration.ofMinutes(15);

    /** Per-step deadlines keyed by {@link Q2rSagaStep#name()}. */
    private Map<String, Duration> stepDeadlines = new LinkedHashMap<>();

    public Duration effectiveStuckAlertAfter() {
        if (stuckAlertAfter == null || stuckAlertAfter.isNegative()) {
            return Duration.ofMinutes(15);
        }
        return stuckAlertAfter;
    }

    public Duration deadlineFor(Q2rSagaStep step) {
        if (step == null) {
            return defaultStepDeadline;
        }
        Duration configured = stepDeadlines.get(step.name());
        return configured != null ? configured : defaultStepDeadline;
    }

    public void setBackoffJitterFactor(double backoffJitterFactor) {
        this.backoffJitterFactor = clampJitterFactor(backoffJitterFactor);
    }

    /**
     * Computes bounded exponential backoff for a retry attempt (attempt 2 -> initialBackoff, attempt 3 -> initial * multiplier, ...).
     * Returns exact deterministic backoff when {@link #backoffJitterFactor} is {@code 0.0}, or applies symmetric bounded
     * jitter via {@link ThreadLocalRandom} when {@code > 0.0} (ADR-027 D-03).
     */
    public Duration backoffForAttempt(int attempt) {
        double jitter = clampJitterFactor(backoffJitterFactor);
        if (jitter <= 0.0) {
            return backoffForAttempt(attempt, () -> 0.5);
        }
        return backoffForAttempt(attempt, ThreadLocalRandom.current()::nextDouble);
    }

    /**
     * Computes bounded exponential backoff with symmetric jitter using a caller-supplied unit random draw in
     * {@code [0.0, 1.0]}: {@code baseMs * (1.0 + jitter * (2.0 * u - 1.0))}, clamped strictly to {@code [0, maxBackoff]}.
     */
    public Duration backoffForAttempt(int attempt, DoubleSupplier randomUnit) {
        if (attempt <= 1 || initialBackoff == null || initialBackoff.isZero() || initialBackoff.isNegative()) {
            return Duration.ZERO;
        }
        double factor = Math.pow(Math.max(1.0, backoffMultiplier), attempt - 2);
        long maxMs = maxBackoff == null ? Long.MAX_VALUE : Math.max(0L, maxBackoff.toMillis());
        long baseMs = Math.min(Math.round(initialBackoff.toMillis() * factor), maxMs);
        double jitter = clampJitterFactor(backoffJitterFactor);
        if (jitter <= 0.0 || randomUnit == null) {
            return Duration.ofMillis(baseMs);
        }
        double rawU = randomUnit.getAsDouble();
        double u = Double.isNaN(rawU) ? 0.5 : Math.max(0.0, Math.min(1.0, rawU));
        double multiplier = 1.0 + jitter * (2.0 * u - 1.0);
        long jitteredMs = Math.round(baseMs * multiplier);
        long boundedMs = Math.max(0L, Math.min(jitteredMs, maxMs));
        return Duration.ofMillis(boundedMs);
    }

    private static double clampJitterFactor(double value) {
        if (Double.isNaN(value) || value <= 0.0) {
            return 0.0;
        }
        return Math.min(1.0, value);
    }
}
