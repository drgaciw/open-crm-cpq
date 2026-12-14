package com.opencrm.contract.usage.ingestion;

import com.opencrm.common.event.dto.UsageIngestedEvent;
import com.opencrm.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tenant-scoped capacity meter definitions (DRG-557) and idempotent usage ingestion (DRG-470 / BC-09-02).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Duplicate {@code (tenantId, idempotencyKey)} with matching SHA-256 payload digest replays cleanly
 *       ({@code created = false}, {@code replayed = true}, zero duplicate rows, zero duplicate events).</li>
 *   <li>Duplicate {@code (tenantId, idempotencyKey)} with mismatched digest fails closed with
 *       {@code 409 IDEMPOTENCY_CONFLICT}.</li>
 *   <li>Late-arriving readings preserve their true measurement {@code windowStart}/{@code windowEnd}
 *       (never overwritten with {@code ingestedAt}) and flag {@code lateArrival = true}.</li>
 *   <li>{@link UsageIngestionEventPort#publishIngested} fires ONLY on initial creation ({@code created == true}).</li>
 * </ul>
 */
@Slf4j
@Service
public class UsageIngestionService {

    public static final String TENANT_REQUIRED_CODE = "TENANT_REQUIRED";
    public static final String METER_CODE_EXISTS = "METER_CODE_EXISTS";
    public static final String UNKNOWN_METER_DEFINITION = "UNKNOWN_METER_DEFINITION";
    public static final String UNIT_OF_MEASURE_MISMATCH = "UNIT_OF_MEASURE_MISMATCH";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String INVALID_USAGE_QUANTITY = "INVALID_USAGE_QUANTITY";
    public static final String INVALID_USAGE_WINDOW = "INVALID_USAGE_WINDOW";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    private static final String EVENT_TYPE_USAGE_INGESTED = "UsageIngested";
    private static final int EVENT_VERSION_V1 = 1;
    private static final int DEFAULT_GRACE_HOURS = 24;

    private final MeterDefinitionRepository meterRepository;
    private final UsageRecordRepository usageRepository;
    private final UsageIngestionEventPort eventPort;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;

    @Autowired
    public UsageIngestionService(
            MeterDefinitionRepository meterRepository,
            UsageRecordRepository usageRepository,
            UsageIngestionEventPort eventPort,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this(meterRepository, usageRepository, eventPort,
                transactionManagerProvider == null ? null : transactionManagerProvider.getIfAvailable(),
                Clock.systemUTC());
    }

    public UsageIngestionService(
            MeterDefinitionRepository meterRepository,
            UsageRecordRepository usageRepository,
            UsageIngestionEventPort eventPort) {
        this(meterRepository, usageRepository, eventPort, null, Clock.systemUTC());
    }

    UsageIngestionService(
            MeterDefinitionRepository meterRepository,
            UsageRecordRepository usageRepository,
            UsageIngestionEventPort eventPort,
            Clock clock) {
        this(meterRepository, usageRepository, eventPort, null, clock);
    }

    UsageIngestionService(
            MeterDefinitionRepository meterRepository,
            UsageRecordRepository usageRepository,
            UsageIngestionEventPort eventPort,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.meterRepository = meterRepository;
        this.usageRepository = usageRepository;
        this.eventPort = eventPort;
        this.transactionManager = transactionManager;
        this.clock = clock;
    }

    /** Creates a tenant-scoped capacity/usage meter definition (DRG-557). */
    @Transactional
    public MeterDefinitionDto createMeter(UUID tenantId, String actor, CreateMeterDefinitionRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String metricCode = requireText(request.metricCode(), "metricCode");
        String displayName = requireText(request.displayName(), "displayName");
        String unitOfMeasure = requireText(request.unitOfMeasure(), "unitOfMeasure");
        if (request.metricCategory() == null) {
            throw new BusinessException("metricCategory is required", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        int graceHours = request.lateArrivalGraceHours() == null ? DEFAULT_GRACE_HOURS : request.lateArrivalGraceHours();
        if (graceHours < 0) {
            throw new BusinessException("lateArrivalGraceHours must be non-negative",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }

        if (meterRepository.findByTenantIdAndMetricCode(verifiedTenant, metricCode).isPresent()) {
            throw meterExists(metricCode);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        MeterDefinition entity = MeterDefinition.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .metricCode(metricCode)
                .metricCategory(request.metricCategory())
                .displayName(displayName)
                .unitOfMeasure(unitOfMeasure)
                .lateArrivalGraceHours(graceHours)
                .active(request.active() == null || request.active())
                .description(trimToNull(request.description()))
                .createdAt(now)
                .createdBy(normalizeActor(actor))
                .build();

        MeterDefinition saved;
        try {
            saved = meterRepository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException ex) {
            if (String.valueOf(ex.getMostSpecificCause().getMessage()).contains("uq_meter_definitions_tenant_metric")) {
                throw meterExists(metricCode);
            }
            throw ex;
        }

        log.info("Created meter definition {} (tenant={}, metricCode={}, category={})",
                saved.getId(), verifiedTenant, saved.getMetricCode(), saved.getMetricCategory());
        return toMeterDto(saved);
    }

    /** Lists all meter definitions strictly within the caller's tenant. */
    @Transactional(readOnly = true)
    public List<MeterDefinitionDto> listMeters(UUID tenantId) {
        UUID verifiedTenant = requireTenant(tenantId);
        return meterRepository.findByTenantIdOrderByMetricCodeAsc(verifiedTenant).stream()
                .map(UsageIngestionService::toMeterDto)
                .toList();
    }

    /**
     * Ingests a usage reading idempotently within the caller's tenant (DRG-470).
     */
    public IngestUsageOutcome ingest(UUID tenantId, String actor, IngestUsageRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String idempotencyKey = requireText(request.idempotencyKey(), "idempotencyKey");
        String subscriptionId = requireText(request.subscriptionId(), "subscriptionId");
        String metricCode = requireText(request.metricCode(), "metricCode");
        String sourceSystem = requireText(request.sourceSystem(), "sourceSystem");
        String contractId = trimToNull(request.contractId());
        String sourceReference = trimToNull(request.sourceReference());

        if (request.quantity() == null || request.quantity().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("quantity must be non-negative",
                    HttpStatus.BAD_REQUEST, INVALID_USAGE_QUANTITY);
        }
        if (request.windowStart() == null || request.windowEnd() == null
                || !request.windowEnd().isAfter(request.windowStart())) {
            throw new BusinessException("windowEnd must be strictly after windowStart",
                    HttpStatus.BAD_REQUEST, INVALID_USAGE_WINDOW);
        }

        BigDecimal normalizedQuantity = request.quantity()
                .setScale(UsagePayloadDigest.QUANTITY_SCALE, UsagePayloadDigest.ROUNDING);
        Instant windowStart = request.windowStart().truncatedTo(ChronoUnit.MICROS);
        Instant windowEnd = request.windowEnd().truncatedTo(ChronoUnit.MICROS);
        String requestedUnit = trimToNull(request.unitOfMeasure());
        boolean callerLateArrival = Boolean.TRUE.equals(request.lateArrival());

        try {
            return executeInNewTransaction(false, () -> ingestAttempt(
                    verifiedTenant, actor, idempotencyKey, subscriptionId, contractId, metricCode,
                    normalizedQuantity, requestedUnit, windowStart, windowEnd,
                    sourceSystem, sourceReference, callerLateArrival));
        } catch (DataIntegrityViolationException ex) {
            if (isIdempotencyConstraintViolation(ex)) {
                return executeInNewTransaction(true, () -> resolveConcurrentIdempotencyRace(
                        verifiedTenant, idempotencyKey, subscriptionId, contractId, metricCode,
                        normalizedQuantity, requestedUnit, windowStart, windowEnd,
                        sourceSystem, sourceReference, callerLateArrival));
            }
            throw ex;
        }
    }

    private IngestUsageOutcome ingestAttempt(
            UUID verifiedTenant,
            String actor,
            String idempotencyKey,
            String subscriptionId,
            String contractId,
            String metricCode,
            BigDecimal normalizedQuantity,
            String requestedUnit,
            Instant windowStart,
            Instant windowEnd,
            String sourceSystem,
            String sourceReference,
            boolean callerLateArrival) {
        Optional<MeterDefinition> activeMeterOpt = meterRepository
                .findByTenantIdAndMetricCode(verifiedTenant, metricCode)
                .filter(meterDefinition -> meterDefinition.isActive());

        Optional<UsageRecord> existingOpt = usageRepository.findByTenantIdAndIdempotencyKey(
                verifiedTenant, idempotencyKey);
        if (existingOpt.isPresent()) {
            UsageRecord existing = existingOpt.get();
            String unitForDigest = requestedUnit != null
                    ? requestedUnit
                    : activeMeterOpt.map(meterDefinition -> meterDefinition.getUnitOfMeasure()).orElse(existing.getUnitOfMeasure());
            String digest = UsagePayloadDigest.compute(
                    verifiedTenant, subscriptionId, contractId, metricCode,
                    normalizedQuantity, unitForDigest, windowStart, windowEnd,
                    sourceSystem, sourceReference, callerLateArrival);
            if (existing.getPayloadDigest().equals(digest)) {
                log.debug("Idempotent usage replay key={} tenant={} recordId={}",
                        idempotencyKey, verifiedTenant, existing.getId());
                return new IngestUsageOutcome(toUsageDto(existing, true), false);
            }
            throw idempotencyConflict(idempotencyKey);
        }

        MeterDefinition meter = activeMeterOpt.orElseThrow(() -> new BusinessException(
                "Active meter definition not found for metricCode: " + metricCode,
                HttpStatus.BAD_REQUEST,
                UNKNOWN_METER_DEFINITION));

        String canonicalUnit = meter.getUnitOfMeasure().trim();
        if (requestedUnit != null && !requestedUnit.equalsIgnoreCase(canonicalUnit)) {
            throw new BusinessException(
                    "unitOfMeasure '" + requestedUnit + "' does not match meter canonical unit '"
                            + canonicalUnit + "' for metricCode: " + metricCode,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    UNIT_OF_MEASURE_MISMATCH);
        }

        String digest = UsagePayloadDigest.compute(
                verifiedTenant, subscriptionId, contractId, metricCode,
                normalizedQuantity, canonicalUnit, windowStart, windowEnd,
                sourceSystem, sourceReference, callerLateArrival);

        Instant ingestedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean lateArrival = callerLateArrival
                || ingestedAt.isAfter(windowEnd.plus(Duration.ofHours(meter.getLateArrivalGraceHours())));

        UsageRecord entity = UsageRecord.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .idempotencyKey(idempotencyKey)
                .payloadDigest(digest)
                .subscriptionId(subscriptionId)
                .contractId(contractId)
                .metricCode(metricCode)
                .quantity(normalizedQuantity)
                .unitOfMeasure(canonicalUnit)
                .windowStart(windowStart)
                .windowEnd(windowEnd)
                .ingestedAt(ingestedAt)
                .lateArrival(lateArrival)
                .sourceSystem(sourceSystem)
                .sourceReference(sourceReference)
                .createdAt(ingestedAt)
                .createdBy(normalizeActor(actor))
                .build();

        UsageRecord saved = usageRepository.saveAndFlush(entity);

        eventPort.publishIngested(new UsageIngestedEvent(
                EVENT_TYPE_USAGE_INGESTED,
                EVENT_VERSION_V1,
                saved.getId().toString(),
                saved.getIdempotencyKey(),
                saved.getTenantId().toString(),
                saved.getSubscriptionId(),
                saved.getContractId(),
                saved.getMetricCode(),
                saved.getQuantity(),
                saved.getUnitOfMeasure(),
                saved.getWindowStart(),
                saved.getWindowEnd(),
                saved.getIngestedAt(),
                saved.getSourceSystem()));

        log.info("Ingested usage record {} (tenant={}, sub={}, metric={}, qty={}, lateArrival={})",
                saved.getId(), verifiedTenant, saved.getSubscriptionId(),
                saved.getMetricCode(), saved.getQuantity(), saved.isLateArrival());
        return new IngestUsageOutcome(toUsageDto(saved, false), true);
    }

    private IngestUsageOutcome resolveConcurrentIdempotencyRace(
            UUID verifiedTenant,
            String idempotencyKey,
            String subscriptionId,
            String contractId,
            String metricCode,
            BigDecimal normalizedQuantity,
            String requestedUnit,
            Instant windowStart,
            Instant windowEnd,
            String sourceSystem,
            String sourceReference,
            boolean callerLateArrival) {
        UsageRecord winner = usageRepository.findByTenantIdAndIdempotencyKey(verifiedTenant, idempotencyKey)
                .orElseThrow(() -> idempotencyConflict(idempotencyKey));
        String unitForDigest = requestedUnit != null ? requestedUnit : winner.getUnitOfMeasure();
        String digest = UsagePayloadDigest.compute(
                verifiedTenant, subscriptionId, contractId, metricCode,
                normalizedQuantity, unitForDigest, windowStart, windowEnd,
                sourceSystem, sourceReference, callerLateArrival);
        if (winner.getPayloadDigest().equals(digest)) {
            log.debug("Recovered concurrent idempotent usage replay key={} tenant={} recordId={}",
                    idempotencyKey, verifiedTenant, winner.getId());
            return new IngestUsageOutcome(toUsageDto(winner, true), false);
        }
        throw idempotencyConflict(idempotencyKey);
    }

    private <T> T executeInNewTransaction(boolean readOnly, java.util.function.Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(readOnly);
        return template.execute(_ -> action.get());
    }

    private static boolean isIdempotencyConstraintViolation(DataIntegrityViolationException ex) {
        Throwable curr = ex;
        while (curr != null) {
            if (curr.getMessage() != null && curr.getMessage().contains("uq_usage_records_tenant_idempotency")) {
                return true;
            }
            if (curr instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
                return true;
            }
            curr = curr.getCause();
        }
        return false;
    }

    /** Lists tenant-scoped usage records filtered by subscriptionId and optional metricCode/from/to. */
    @Transactional(readOnly = true)
    public List<UsageRecordDto> listUsageRecords(
            UUID tenantId,
            String subscriptionId,
            String metricCode,
            Instant from,
            Instant to) {
        UUID verifiedTenant = requireTenant(tenantId);
        String sub = requireText(subscriptionId, "subscriptionId");
        String metric = trimToNull(metricCode);

        if (from != null && to != null && !to.isAfter(from)) {
            throw new BusinessException("to must be strictly after from",
                    HttpStatus.BAD_REQUEST, INVALID_USAGE_WINDOW);
        }

        List<UsageRecord> rows;
        if (from != null && to != null) {
            rows = metric != null
                    ? usageRepository.findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                            verifiedTenant, sub, metric, from, to)
                    : usageRepository.findByTenantIdAndSubscriptionIdAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                            verifiedTenant, sub, from, to);
        } else {
            List<UsageRecord> base = metric != null
                    ? usageRepository.findByTenantIdAndSubscriptionIdAndMetricCodeOrderByWindowStartAscIdAsc(
                            verifiedTenant, sub, metric)
                    : usageRepository.findByTenantIdAndSubscriptionIdOrderByWindowStartAscIdAsc(
                            verifiedTenant, sub);
            rows = base.stream()
                    .filter(r -> from == null || r.getWindowEnd().isAfter(from))
                    .filter(r -> to == null || r.getWindowStart().isBefore(to))
                    .toList();
        }

        return rows.stream().map(r -> toUsageDto(r, false)).toList();
    }

    private static MeterDefinitionDto toMeterDto(MeterDefinition m) {
        return new MeterDefinitionDto(
                m.getId(),
                m.getTenantId(),
                m.getMetricCode(),
                m.getMetricCategory(),
                m.getDisplayName(),
                m.getUnitOfMeasure(),
                m.getLateArrivalGraceHours(),
                m.isActive(),
                m.getDescription(),
                m.getCreatedAt(),
                m.getCreatedBy());
    }

    private static UsageRecordDto toUsageDto(UsageRecord r, boolean replayed) {
        return new UsageRecordDto(
                r.getId(),
                r.getTenantId(),
                r.getIdempotencyKey(),
                r.getPayloadDigest(),
                r.getSubscriptionId(),
                r.getContractId(),
                r.getMetricCode(),
                r.getQuantity(),
                r.getUnitOfMeasure(),
                r.getWindowStart(),
                r.getWindowEnd(),
                r.getIngestedAt(),
                r.isLateArrival(),
                r.getSourceSystem(),
                r.getSourceReference(),
                replayed);
    }

    private static UUID requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, TENANT_REQUIRED_CODE);
        }
        return tenantId;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(field + " is required", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        return value.trim();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalizeActor(String actor) {
        if (actor == null || actor.isBlank()) {
            throw new BusinessException("Actor is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED_CODE);
        }
        return actor.trim();
    }

    private static BusinessException meterExists(String metricCode) {
        return new BusinessException("Meter definition already exists for metricCode: " + metricCode,
                HttpStatus.CONFLICT, METER_CODE_EXISTS);
    }

    private static BusinessException idempotencyConflict(String idempotencyKey) {
        return new BusinessException("Idempotency key '" + idempotencyKey
                + "' was already ingested with a different usage payload",
                HttpStatus.CONFLICT, IDEMPOTENCY_CONFLICT);
    }
}
