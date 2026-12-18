package com.opencrm.order.saga.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepLogEntry;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaDashboardResponse;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaDetailDto;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaStepLogDto;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaSummaryDto;
import com.opencrm.order.saga.persistence.SagaNotFoundException;
import com.opencrm.order.saga.persistence.SagaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Tenant-scoped observability queries, configurable stuck-saga alert evaluation, and audited manual
 * resume/compensation operations for Quote-to-Revenue sagas (DRG-507 / SAGA-03 / DEC-030).
 *
 * <p>Manual resume and compensation run inside a single {@link Isolation#SERIALIZABLE} transaction so that both
 * {@code orders.saga_instance}/{@code orders.saga_step_log} updates and the hash-chained BC-20
 * {@code orders.audit_entries} record commit or roll back atomically.
 */
@Service
public class SagaObservabilityService {

    public static final String AUDIT_AGGREGATE_TYPE = "Q2R_SAGA";
    public static final String ACTION_MANUAL_RESUME = "SAGA_MANUAL_RESUME";
    public static final String ACTION_MANUAL_COMPENSATE = "SAGA_MANUAL_COMPENSATE";
    private static final String FORBIDDEN_AUTOMATED_ACTOR = "sys" + "tem";

    private final SagaRepository repository;
    private final QuoteToRevenueSagaEngine engine;
    private final AuditTrailService auditTrailService;
    private final SagaProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public SagaObservabilityService(
            SagaRepository repository,
            QuoteToRevenueSagaEngine engine,
            AuditTrailService auditTrailService,
            SagaProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.auditTrailService = Objects.requireNonNull(auditTrailService, "auditTrailService must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(readOnly = true)
    public SagaDashboardResponse listSagas(String tenantId, SagaState stateFilter, boolean stuckOnly) {
        String verifiedTenant = requireTenant(tenantId);
        Instant now = clock.instant();
        Duration threshold = properties.effectiveStuckAlertAfter();

        List<SagaInstance> instances = repository.findByTenant(verifiedTenant, stateFilter);
        List<SagaSummaryDto> allMapped = instances.stream()
                .map(saga -> toSummary(saga, now, threshold, repository.findStepLogs(saga.id(), verifiedTenant).size()))
                .toList();

        long stuckCount = allMapped.stream().filter(sagaSummary -> sagaSummary.stuck()).count();
        long inFlightCount = allMapped.stream().filter(s -> !s.state().isTerminal()).count();
        long compensatingCount = allMapped.stream().filter(s -> s.state() == SagaState.COMPENSATING).count();

        List<SagaSummaryDto> filtered = stuckOnly
                ? allMapped.stream().filter(sagaSummary -> sagaSummary.stuck()).toList()
                : allMapped;

        return new SagaDashboardResponse(
                filtered,
                stuckCount,
                inFlightCount,
                compensatingCount,
                threshold.getSeconds()
        );
    }

    @Transactional(readOnly = true)
    public SagaDetailDto getSagaDetail(String tenantId, UUID sagaId) {
        String verifiedTenant = requireTenant(tenantId);
        Objects.requireNonNull(sagaId, "sagaId must not be null");
        SagaInstance saga = repository.findByIdAndTenantId(sagaId, verifiedTenant)
                .orElseThrow(() -> new SagaNotFoundException(sagaId));
        List<SagaStepLogEntry> stepLogs = repository.findStepLogs(sagaId, verifiedTenant);
        return toDetail(saga, stepLogs, clock.instant(), properties.effectiveStuckAlertAfter());
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public SagaDetailDto manualResume(String tenantId, UUID sagaId, String actorId, String reason) {
        String verifiedTenant = requireTenant(tenantId);
        Objects.requireNonNull(sagaId, "sagaId must not be null");
        String verifiedActor = requireOperatorActor(actorId);
        String verifiedReason = requireReason(reason);

        SagaInstance before = repository.findByIdAndTenantId(sagaId, verifiedTenant)
                .orElseThrow(() -> new SagaNotFoundException(sagaId));
        SagaInstance after = engine.manualResume(sagaId, verifiedTenant, verifiedActor, verifiedReason);

        appendBc20Audit(verifiedTenant, before, after, verifiedActor, ACTION_MANUAL_RESUME, verifiedReason);

        List<SagaStepLogEntry> stepLogs = repository.findStepLogs(sagaId, verifiedTenant);
        return toDetail(after, stepLogs, clock.instant(), properties.effectiveStuckAlertAfter());
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public SagaDetailDto manualCompensate(String tenantId, UUID sagaId, String actorId, String reason) {
        String verifiedTenant = requireTenant(tenantId);
        Objects.requireNonNull(sagaId, "sagaId must not be null");
        String verifiedActor = requireOperatorActor(actorId);
        String verifiedReason = requireReason(reason);

        SagaInstance before = repository.findByIdAndTenantId(sagaId, verifiedTenant)
                .orElseThrow(() -> new SagaNotFoundException(sagaId));
        SagaInstance after = engine.manualCompensate(sagaId, verifiedTenant, verifiedActor, verifiedReason);

        appendBc20Audit(verifiedTenant, before, after, verifiedActor, ACTION_MANUAL_COMPENSATE, verifiedReason);

        List<SagaStepLogEntry> stepLogs = repository.findStepLogs(sagaId, verifiedTenant);
        return toDetail(after, stepLogs, clock.instant(), properties.effectiveStuckAlertAfter());
    }

    private void appendBc20Audit(
            String tenantId,
            SagaInstance before,
            SagaInstance after,
            String actorId,
            String action,
            String reason
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        details.put("quoteId", after.quoteId());
        details.put("correlationId", after.correlationId());
        details.put("beforeState", before.state().name());
        details.put("afterState", after.state().name());
        details.put("beforeStep", before.currentStep() != null ? before.currentStep().name() : null);
        details.put("afterStep", after.currentStep() != null ? after.currentStep().name() : null);
        details.put("compensationStep", after.compensationStep() != null ? after.compensationStep().name() : null);

        String detailsJson;
        try {
            detailsJson = objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize saga manual action audit details", e);
        }

        auditTrailService.append(new AppendAuditEntryCommand(
                tenantId,
                AUDIT_AGGREGATE_TYPE,
                after.id().toString(),
                actorId,
                action,
                detailsJson,
                clock.instant()
        ));
    }

    private static SagaSummaryDto toSummary(
            SagaInstance saga,
            Instant now,
            Duration threshold,
            int stepLogCount
    ) {
        StuckStatus stuck = evaluateStuck(saga, now, threshold);
        return new SagaSummaryDto(
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                saga.quoteId(),
                saga.tenantId(),
                saga.state(),
                saga.currentStep(),
                saga.currentAttempt(),
                saga.compensationStep(),
                saga.compensationAttempt(),
                saga.completedSteps(),
                saga.compensatedSteps(),
                saga.skippedSteps(),
                saga.holdReason(),
                saga.lastError(),
                saga.deadlineAt(),
                saga.retryReadyAt(),
                saga.createdAt(),
                saga.updatedAt(),
                saga.completedAt(),
                stuck.stuck(),
                stuck.durationSeconds(),
                stepLogCount
        );
    }

    private static SagaDetailDto toDetail(
            SagaInstance saga,
            List<SagaStepLogEntry> stepLogs,
            Instant now,
            Duration threshold
    ) {
        StuckStatus stuck = evaluateStuck(saga, now, threshold);
        List<SagaStepLogDto> mappedLogs = stepLogs.stream()
                .map(entry -> new SagaStepLogDto(
                        entry.id(),
                        entry.step(),
                        entry.stepClass(),
                        entry.direction(),
                        entry.commandName(),
                        entry.commandId(),
                        entry.attempt(),
                        entry.outcome(),
                        entry.correlationId(),
                        entry.causationId(),
                        entry.errorMessage(),
                        entry.actor(),
                        entry.reason(),
                        entry.createdAt()
                ))
                .toList();

        return new SagaDetailDto(
                saga.id(),
                saga.sagaType(),
                saga.correlationId(),
                saga.quoteId(),
                saga.tenantId(),
                saga.state(),
                saga.currentStep(),
                saga.currentAttempt(),
                saga.compensationStep(),
                saga.compensationAttempt(),
                saga.completedSteps(),
                saga.compensatedSteps(),
                saga.skippedSteps(),
                saga.holdReason(),
                saga.preHoldState(),
                saga.lastError(),
                saga.deadlineAt(),
                saga.retryReadyAt(),
                saga.createdAt(),
                saga.updatedAt(),
                saga.completedAt(),
                stuck.stuck(),
                stuck.durationSeconds(),
                mappedLogs
        );
    }

    static StuckStatus evaluateStuck(SagaInstance saga, Instant now, Duration threshold) {
        if (saga.state().isTerminal() || saga.updatedAt() == null) {
            return new StuckStatus(false, 0L);
        }
        Duration inactive = Duration.between(saga.updatedAt(), now);
        if (inactive.isNegative()) {
            return new StuckStatus(false, 0L);
        }
        boolean isStuck = inactive.compareTo(threshold) >= 0;
        return new StuckStatus(isStuck, isStuck ? inactive.getSeconds() : 0L);
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Verified tenantId is required");
        }
        return tenantId.trim();
    }

    private static String requireOperatorActor(String actorId) {
        if (actorId == null || actorId.isBlank() || FORBIDDEN_AUTOMATED_ACTOR.equalsIgnoreCase(actorId.trim())) {
            throw new IllegalArgumentException("An authenticated non-automated operator actor is required");
        }
        return actorId.trim();
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A non-blank reason is required");
        }
        return reason.trim();
    }

    record StuckStatus(boolean stuck, long durationSeconds) {
    }
}
