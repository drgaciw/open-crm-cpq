package com.opencrm.order.saga.config;

import com.opencrm.order.saga.model.Q2rSagaStep;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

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

    /** Fallback deadline if a step has no explicit entry in {@link #stepDeadlines}. */
    private Duration defaultStepDeadline = Duration.ofMinutes(30);

    /** Polling interval for the scheduled deadline sweeper. */
    private Duration sweeperInterval = Duration.ofSeconds(15);

    /** Maximum number of due sagas leased per sweep via {@code FOR UPDATE SKIP LOCKED}. */
    private int sweeperBatchSize = 25;

    /** Per-step deadlines keyed by {@link Q2rSagaStep#name()}. */
    private Map<String, Duration> stepDeadlines = new LinkedHashMap<>();

    public Duration deadlineFor(Q2rSagaStep step) {
        if (step == null) {
            return defaultStepDeadline;
        }
        Duration configured = stepDeadlines.get(step.name());
        return configured != null ? configured : defaultStepDeadline;
    }

    /**
     * Computes bounded exponential backoff for a retry attempt (attempt 2 -> initialBackoff, attempt 3 -> initial * multiplier, ...).
     */
    public Duration backoffForAttempt(int attempt) {
        if (attempt <= 1 || initialBackoff.isZero() || initialBackoff.isNegative()) {
            return Duration.ZERO;
        }
        double factor = Math.pow(Math.max(1.0, backoffMultiplier), attempt - 2);
        long computedMs = Math.round(initialBackoff.toMillis() * factor);
        long maxMs = Math.max(0L, maxBackoff.toMillis());
        return Duration.ofMillis(Math.min(computedMs, maxMs));
    }
}
