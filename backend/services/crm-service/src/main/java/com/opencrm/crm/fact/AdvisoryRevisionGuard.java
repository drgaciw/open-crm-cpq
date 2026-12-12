package com.opencrm.crm.fact;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A3.2 out-of-order subject revision evaluation guard.
 *
 * <p>Prevents stale asynchronous advisory responses from overwriting newer subject revisions and enforces
 * duplicate-delivery idempotency:
 * <ul>
 *   <li>When an advisory evaluation for {@code Lead v8} arrives before {@code Lead v7}, {@code v8} stays
 *       {@link RevisionDisposition#CURRENT}/visible and the late {@code v7} arrival is recorded as
 *       {@link RevisionDisposition#SUPERSEDED}.</li>
 *   <li>Duplicate deliveries keyed by {@code (tenantId, subjectType, subjectId, subjectVersion, evaluationId)}
 *       collapse idempotently so at most ONE logical record is stored per evaluation and ZERO subject edits
 *       or proposals are created.</li>
 * </ul>
 */
@Component
public class AdvisoryRevisionGuard {

    public enum RevisionDisposition {
        CURRENT,
        SUPERSEDED
    }

    public record AdvisoryEvaluationCommand(
            String tenantId,
            String subjectType,
            Long subjectId,
            long subjectVersion,
            String evaluationId,
            String payloadSummary) {
    }

    public record AdvisoryEvaluationRecord(
            String tenantId,
            String subjectType,
            Long subjectId,
            long subjectVersion,
            String evaluationId,
            String payloadSummary,
            RevisionDisposition disposition,
            boolean duplicateReplay,
            boolean subjectMutated,
            Instant recordedAt) {
    }

    private record SubjectKey(String tenantId, String subjectType, Long subjectId) {
    }

    private record IdempotencyKey(
            String tenantId,
            String subjectType,
            Long subjectId,
            long subjectVersion,
            String evaluationId) {
    }

    private static final class SubjectState {
        private long highestVersion = Long.MIN_VALUE;
        private final Map<IdempotencyKey, AdvisoryEvaluationRecord> byIdempotencyKey = new LinkedHashMap<>();
    }

    private final Clock clock;
    private final ConcurrentHashMap<SubjectKey, SubjectState> subjectStates = new ConcurrentHashMap<>();

    @Autowired
    public AdvisoryRevisionGuard() {
        this(Clock.systemUTC());
    }

    AdvisoryRevisionGuard(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Records an advisory evaluation result under strict revision ordering and duplicate-replay idempotency.
     * Never mutates the target Lead/Contact/Organization record ({@code subjectMutated = false}).
     */
    public AdvisoryEvaluationRecord recordEvaluation(AdvisoryEvaluationCommand command) {
        Objects.requireNonNull(command, "command is required");
        String tenant = requireNonBlank(command.tenantId(), "tenantId");
        String subjectType = requireNonBlank(command.subjectType(), "subjectType").toUpperCase(Locale.ROOT);
        if (command.subjectId() == null || command.subjectId() <= 0L) {
            throw new IllegalArgumentException("subjectId must be positive");
        }
        if (command.subjectVersion() < 0L) {
            throw new IllegalArgumentException("subjectVersion must be non-negative");
        }
        String evaluationId = requireNonBlank(command.evaluationId(), "evaluationId");

        SubjectKey subjectKey = new SubjectKey(tenant, subjectType, command.subjectId());
        IdempotencyKey idempotencyKey = new IdempotencyKey(
                tenant, subjectType, command.subjectId(), command.subjectVersion(), evaluationId);
        SubjectState state = subjectStates.computeIfAbsent(subjectKey, ignored -> new SubjectState());

        synchronized (state) {
            AdvisoryEvaluationRecord existing = state.byIdempotencyKey.get(idempotencyKey);
            if (existing != null) {
                return new AdvisoryEvaluationRecord(
                        existing.tenantId(),
                        existing.subjectType(),
                        existing.subjectId(),
                        existing.subjectVersion(),
                        existing.evaluationId(),
                        existing.payloadSummary(),
                        existing.disposition(),
                        true,
                        false,
                        existing.recordedAt());
            }

            Instant now = clock.instant();
            RevisionDisposition disposition;
            if (command.subjectVersion() >= state.highestVersion) {
                // Supersede any previously CURRENT records with a strictly older version
                for (Map.Entry<IdempotencyKey, AdvisoryEvaluationRecord> entry : state.byIdempotencyKey.entrySet()) {
                    AdvisoryEvaluationRecord prev = entry.getValue();
                    if (prev.disposition() == RevisionDisposition.CURRENT
                            && prev.subjectVersion() < command.subjectVersion()) {
                        entry.setValue(new AdvisoryEvaluationRecord(
                                prev.tenantId(),
                                prev.subjectType(),
                                prev.subjectId(),
                                prev.subjectVersion(),
                                prev.evaluationId(),
                                prev.payloadSummary(),
                                RevisionDisposition.SUPERSEDED,
                                prev.duplicateReplay(),
                                false,
                                prev.recordedAt()));
                    }
                }
                state.highestVersion = command.subjectVersion();
                disposition = RevisionDisposition.CURRENT;
            } else {
                // Out-of-order late arrival (e.g. Lead v7 arriving after Lead v8): record SUPERSEDED, never overwrite v8
                disposition = RevisionDisposition.SUPERSEDED;
            }

            AdvisoryEvaluationRecord stored = new AdvisoryEvaluationRecord(
                    tenant,
                    subjectType,
                    command.subjectId(),
                    command.subjectVersion(),
                    evaluationId,
                    command.payloadSummary(),
                    disposition,
                    false,
                    false,
                    now);
            state.byIdempotencyKey.put(idempotencyKey, stored);
            return stored;
        }
    }

    public Optional<AdvisoryEvaluationRecord> currentVisible(String tenantId, String subjectType, Long subjectId) {
        SubjectKey key = new SubjectKey(
                requireNonBlank(tenantId, "tenantId"),
                requireNonBlank(subjectType, "subjectType").toUpperCase(Locale.ROOT),
                Objects.requireNonNull(subjectId, "subjectId is required"));
        SubjectState state = subjectStates.get(key);
        if (state == null) {
            return Optional.empty();
        }
        synchronized (state) {
            AdvisoryEvaluationRecord latestCurrent = null;
            for (AdvisoryEvaluationRecord rec : state.byIdempotencyKey.values()) {
                if (rec.disposition() == RevisionDisposition.CURRENT) {
                    latestCurrent = rec;
                }
            }
            return Optional.ofNullable(latestCurrent);
        }
    }

    public List<AdvisoryEvaluationRecord> history(String tenantId, String subjectType, Long subjectId) {
        SubjectKey key = new SubjectKey(
                requireNonBlank(tenantId, "tenantId"),
                requireNonBlank(subjectType, "subjectType").toUpperCase(Locale.ROOT),
                Objects.requireNonNull(subjectId, "subjectId is required"));
        SubjectState state = subjectStates.get(key);
        if (state == null) {
            return List.of();
        }
        synchronized (state) {
            return List.copyOf(new ArrayList<>(state.byIdempotencyKey.values()));
        }
    }

    public long logicalRecordCount(String tenantId, String subjectType, Long subjectId, long subjectVersion) {
        return history(tenantId, subjectType, subjectId).stream()
                .filter(rec -> rec.subjectVersion() == subjectVersion)
                .count();
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        return value.strip();
    }
}
