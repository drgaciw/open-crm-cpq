package com.opencrm.contract.usage.persistence;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.common.event.dto.UsageRatedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.usage.ingestion.UsageRecord;
import com.opencrm.contract.usage.ingestion.UsageRecordRepository;
import com.opencrm.contract.usage.rating.CapacityTrueUpInput;
import com.opencrm.contract.usage.rating.CapacityTrueUpPolicyCalculator;
import com.opencrm.contract.usage.rating.CapacityTrueUpResult;
import com.opencrm.contract.usage.rating.RatedTierSlice;
import com.opencrm.contract.usage.rating.UsageObservation;
import com.opencrm.contract.usage.rating.UsagePeriodRateCalculator;
import com.opencrm.contract.usage.rating.UsageRatingException;
import com.opencrm.contract.usage.rating.UsageRatingInput;
import com.opencrm.contract.usage.rating.UsageRatingResult;
import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpPolicyRule;
import com.opencrm.contract.usage.rating.TrueUpPricingMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Atomic {@code SERIALIZABLE} persistence service for DRG-471 period usage rating, DRG-569 capacity true-up
 * assessments, single-emitter {@code UsageRated} v1 outbox publishing, and BC-20 {@link AuditTrailService}
 * hash-chaining.
 *
 * <p>Both write operations run under {@link Isolation#SERIALIZABLE} so domain rows, outbox rows
 * ({@code Propagation.MANDATORY}), and {@code AuditTrailService#append} ({@code Isolation.SERIALIZABLE})
 * execute atomically in a single PostgreSQL transaction.</p>
 */
@Slf4j
@Service
public class UsageRatingPersistenceService {

    public static final String TENANT_REQUIRED_CODE = "TENANT_REQUIRED";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    static final String EVENT_TYPE_USAGE_RATED = "UsageRated";
    static final int EVENT_VERSION_V1 = 1;
    static final String AUDIT_ACTION_RATED = "USAGE_PERIOD_RATED";
    static final String AUDIT_ACTION_TRUEUP = "CAPACITY_TRUEUP_EVALUATED";

    public static final String UNAUTHORIZED_CORRECTION = "UNAUTHORIZED_CORRECTION";
    public static final String ASSESSMENT_FINALIZED_IMMUTABLE = "ASSESSMENT_FINALIZED_IMMUTABLE";

    private final UsageRecordRepository usageRecordRepository;
    private final RatedUsagePeriodRepository ratedPeriodRepository;
    private final CapacityTrueUpAssessmentRepository trueUpRepository;
    private final OutboxUsageRatedEventPublisher outboxUsageRatedEventPublisher;
    private final AuditTrailService auditTrailService;
    private final TrueUpSnapshotEvidenceLoader snapshotEvidenceLoader;
    private final StoredTrueUpTermsLookup storedTermsLookup;
    private final Clock clock;

    @Autowired
    public UsageRatingPersistenceService(
            UsageRecordRepository usageRecordRepository,
            RatedUsagePeriodRepository ratedPeriodRepository,
            CapacityTrueUpAssessmentRepository trueUpRepository,
            OutboxUsageRatedEventPublisher outboxUsageRatedEventPublisher,
            AuditTrailService auditTrailService,
            TrueUpSnapshotEvidenceLoader snapshotEvidenceLoader,
            ObjectProvider<StoredTrueUpTermsLookup> storedTermsLookup) {
        this(usageRecordRepository, ratedPeriodRepository, trueUpRepository,
                outboxUsageRatedEventPublisher, auditTrailService, snapshotEvidenceLoader,
                storedTermsLookup == null ? null : storedTermsLookup.getIfAvailable(), Clock.systemUTC());
    }

    UsageRatingPersistenceService(
            UsageRecordRepository usageRecordRepository,
            RatedUsagePeriodRepository ratedPeriodRepository,
            CapacityTrueUpAssessmentRepository trueUpRepository,
            OutboxUsageRatedEventPublisher outboxUsageRatedEventPublisher,
            AuditTrailService auditTrailService,
            Clock clock) {
        this(usageRecordRepository, ratedPeriodRepository, trueUpRepository,
                outboxUsageRatedEventPublisher, auditTrailService, null, null, clock);
    }

    public UsageRatingPersistenceService(
            UsageRecordRepository usageRecordRepository,
            RatedUsagePeriodRepository ratedPeriodRepository,
            CapacityTrueUpAssessmentRepository trueUpRepository,
            OutboxUsageRatedEventPublisher outboxUsageRatedEventPublisher,
            AuditTrailService auditTrailService,
            TrueUpSnapshotEvidenceLoader snapshotEvidenceLoader,
            Clock clock) {
        this(usageRecordRepository, ratedPeriodRepository, trueUpRepository,
                outboxUsageRatedEventPublisher, auditTrailService, snapshotEvidenceLoader, null, clock);
    }

    public UsageRatingPersistenceService(
            UsageRecordRepository usageRecordRepository,
            RatedUsagePeriodRepository ratedPeriodRepository,
            CapacityTrueUpAssessmentRepository trueUpRepository,
            OutboxUsageRatedEventPublisher outboxUsageRatedEventPublisher,
            AuditTrailService auditTrailService,
            TrueUpSnapshotEvidenceLoader snapshotEvidenceLoader,
            StoredTrueUpTermsLookup storedTermsLookup,
            Clock clock) {
        this.usageRecordRepository = usageRecordRepository;
        this.ratedPeriodRepository = ratedPeriodRepository;
        this.trueUpRepository = trueUpRepository;
        this.outboxUsageRatedEventPublisher = outboxUsageRatedEventPublisher;
        this.auditTrailService = auditTrailService;
        this.snapshotEvidenceLoader = snapshotEvidenceLoader;
        this.storedTermsLookup = storedTermsLookup;
        this.clock = clock;
    }

    /**
     * Deterministically rates a billing period for {@code (tenantId, subscriptionId, metricCode)},
     * persists the frozen {@link RatedUsagePeriod}, publishes {@code UsageRated} v1 via the single
     * outbox emitter, and appends a BC-20 hash-chained {@code AuditEntry} — all in one {@code SERIALIZABLE} tx.
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public RatedUsagePeriodDto ratePeriod(UUID tenantId, String actor, RateUsagePeriodRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        if (request == null || request.schedule() == null) {
            throw UsageRatingException.invalidInput("rate usage period request and schedule are required");
        }
        String subscriptionId = requireText(request.subscriptionId(), "subscriptionId");
        String metricCode = requireText(request.schedule().metricCode(), "schedule.metricCode");
        if (request.billingPeriodStart() == null || request.billingPeriodEnd() == null
                || request.billingPeriodEnd().isBefore(request.billingPeriodStart())) {
            throw UsageRatingException.invalidInput("billingPeriodEnd must not be before billingPeriodStart");
        }

        Optional<RatedUsagePeriod> existing = ratedPeriodRepository
                .findByTenantIdAndSubscriptionIdAndMetricCodeAndBillingPeriodStartAndBillingPeriodEnd(
                        verifiedTenant, subscriptionId, metricCode,
                        request.billingPeriodStart(), request.billingPeriodEnd());
        if (existing.isPresent() && existing.get().isFrozen()) {
            throw UsageRatingException.periodFrozen(
                    "Billing period [" + request.billingPeriodStart() + ".." + request.billingPeriodEnd()
                            + "] for subscription " + subscriptionId + " and metric " + metricCode
                            + " is already finalized and frozen");
        }

        Instant periodStart = request.billingPeriodStart().atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant periodEndExclusive = request.billingPeriodEnd().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        List<UsageObservation> observations = usageRecordRepository
                .findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc(
                        verifiedTenant, subscriptionId, metricCode, periodStart, periodEndExclusive)
                .stream()
                .map(UsageRatingPersistenceService::toObservation)
                .toList();

        boolean includeLateArrivals = request.includeLateArrivals() == null || request.includeLateArrivals();
        UsageRatingResult result = UsagePeriodRateCalculator.rate(new UsageRatingInput(
                verifiedTenant,
                subscriptionId,
                trimToNull(request.contractId()),
                request.billingPeriodStart(),
                request.billingPeriodEnd(),
                request.schedule(),
                observations,
                false,
                includeLateArrivals));

        UUID ratedId = UUID.randomUUID();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String principal = normalizeActor(actor);

        String auditDetails = "sub=" + subscriptionId
                + ";metric=" + metricCode
                + ";period=" + request.billingPeriodStart() + ".." + request.billingPeriodEnd()
                + ";qty=" + result.totalQuantity().toPlainString()
                + ";amount=" + result.ratedAmount().toPlainString()
                + ";currency=" + result.currencyCode()
                + ";schedule=" + result.rateScheduleUuid() + "@v" + result.rateScheduleVersion()
                + ";roundingPolicy=" + result.roundingPolicyVersion()
                + ";traceDigest=" + result.traceDigest();

        AuditEntryDto auditEntry = auditTrailService.append(new AppendAuditEntryCommand(
                verifiedTenant.toString(),
                "RatedUsagePeriod",
                ratedId.toString(),
                principal,
                AUDIT_ACTION_RATED,
                auditDetails,
                now));

        RatedUsagePeriod entity = RatedUsagePeriod.builder()
                .id(ratedId)
                .tenantId(verifiedTenant)
                .subscriptionId(subscriptionId)
                .contractId(trimToNull(request.contractId()))
                .metricCode(metricCode)
                .billingPeriodStart(request.billingPeriodStart())
                .billingPeriodEnd(request.billingPeriodEnd())
                .totalQuantity(result.totalQuantity())
                .includedRecordCount(result.includedRecordCount())
                .excludedLateCount(result.excludedLateCount())
                .ratedAmount(result.ratedAmount())
                .effectiveUnitRate(result.effectiveUnitRate())
                .currencyCode(result.currencyCode())
                .tierModel(result.tierModel())
                .rateScheduleUuid(result.rateScheduleUuid())
                .rateScheduleVersion(result.rateScheduleVersion())
                .roundingPolicyVersion(result.roundingPolicyVersion())
                .frozen(true)
                .traceDigest(result.traceDigest())
                .auditEntryHash(auditEntry.getEntryHash())
                .ratedAt(now)
                .ratedBy(principal)
                .build();

        RatedUsagePeriod saved = ratedPeriodRepository.saveAndFlush(entity);

        outboxUsageRatedEventPublisher.publishRated(new UsageRatedEvent(
                EVENT_TYPE_USAGE_RATED,
                EVENT_VERSION_V1,
                saved.getId().toString(),
                saved.getTenantId().toString(),
                saved.getSubscriptionId(),
                saved.getContractId(),
                saved.getMetricCode(),
                saved.getBillingPeriodStart(),
                saved.getBillingPeriodEnd(),
                saved.getTotalQuantity(),
                saved.getRatedAmount(),
                saved.getCurrencyCode(),
                saved.getTierModel().name(),
                saved.getRateScheduleUuid(),
                saved.getRateScheduleVersion(),
                saved.getTraceDigest(),
                saved.getRatedAt()));

        log.info("Rated usage period {} (tenant={}, sub={}, metric={}, amount={} {}, auditHash={})",
                saved.getId(), verifiedTenant, subscriptionId, metricCode,
                saved.getRatedAmount(), saved.getCurrencyCode(), saved.getAuditEntryHash());
        return toRatedDto(saved, result.slices());
    }

    /**
     * Deterministically evaluates and persists a DRG-569 / DRG-570 capacity true-up assessment
     * from an attested frozen snapshot, pinning snapshot id and content hash, alongside its
     * BC-20 hash-chained {@code AuditEntry} inside one {@code SERIALIZABLE} transaction.
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public CapacityTrueUpAssessmentDto evaluateTrueUp(UUID tenantId, String actor, EvaluateTrueUpRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        if (request == null) {
            throw UsageRatingException.invalidInput("true-up request is required");
        }
        String subscriptionId = requireText(request.subscriptionId(), "subscriptionId");
        String metricCode = requireText(request.metricCode(), "metricCode");
        String currencyCode = requireText(request.currencyCode(), "currencyCode");
        String principal = normalizeActor(actor);

        TrueUpSnapshotEvidence evidence = requireEligibleSnapshot(
                verifiedTenant, request.snapshotId(), subscriptionId, metricCode, trimToNull(request.contractId()));

        Optional<CapacityTrueUpAssessment> existing = trueUpRepository
                .findByTenantIdAndSnapshotId(verifiedTenant, evidence.snapshotId());
        if (existing.isPresent()) {
            return toTrueUpDto(existing.get());
        }

        CapacityTrueUpResult result = priceSnapshot(verifiedTenant, subscriptionId, trimToNull(request.contractId()),
                metricCode, currencyCode, request.contractedEntitlement(), request.assessmentDate(),
                request.candidatePolicies(), evidence);

        return persistAssessment(verifiedTenant, principal, subscriptionId, trimToNull(request.contractId()),
                metricCode, request.assessmentDate(), evidence, result, null, null, null);
    }

    /**
     * DRG-570: authorized correction writes a new assessment linked to the original. The original
     * assessment, snapshot, and hash stay intact.
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public CapacityTrueUpAssessmentDto correctTrueUp(UUID tenantId, String actor, CorrectTrueUpRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        if (request == null) {
            throw UsageRatingException.invalidInput("true-up correction request is required");
        }
        String principal = normalizeActor(actor);
        if (request.correctionApprovalRef() == null || request.correctionApprovalRef().isBlank()
                || request.approverActor() == null || request.approverActor().isBlank()
                || request.approverActor().trim().equalsIgnoreCase(principal)) {
            throw new BusinessException(
                    "Authorized correction requires a non-blank approval reference and an independent approver",
                    HttpStatus.FORBIDDEN, UNAUTHORIZED_CORRECTION);
        }

        CapacityTrueUpAssessment parent = trueUpRepository.findByIdAndTenantId(request.parentAssessmentId(), verifiedTenant)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "CapacityTrueUpAssessment", String.valueOf(request.parentAssessmentId())));
        if (parent.getParentAssessmentId() != null) {
            throw new BusinessException(
                    "Correction must target the original finalized assessment, not a revision",
                    HttpStatus.CONFLICT, ASSESSMENT_FINALIZED_IMMUTABLE);
        }

        TrueUpSnapshotEvidence evidence = requireEligibleSnapshot(
                verifiedTenant, request.correctedSnapshotId(),
                requireText(request.subscriptionId(), "subscriptionId"),
                requireText(request.metricCode(), "metricCode"),
                trimToNull(request.contractId()));

        Optional<CapacityTrueUpAssessment> existing = trueUpRepository
                .findByTenantIdAndSnapshotId(verifiedTenant, evidence.snapshotId());
        if (existing.isPresent()) {
            return toTrueUpDto(existing.get());
        }

        if (!requireText(request.currencyCode(), "currencyCode").equals(parent.getCurrencyCode())) {
            throw UsageRatingException.invalidInput(
                    "Correction currency must match the original assessment currency " + parent.getCurrencyCode());
        }
        TrueUpSnapshotEvidence original = snapshotEvidenceLoader.load(verifiedTenant, parent.getSnapshotId());
        requireCorrectionPreservesOriginalEvidence(original, evidence);

        CapacityTrueUpResult result = priceSnapshot(
                verifiedTenant, parent.getSubscriptionId(), parent.getContractId(), parent.getMetricCode(),
                parent.getCurrencyCode(), request.contractedEntitlement(),
                request.assessmentDate(), request.candidatePolicies(), evidence);
        BigDecimal delta = result.trueUpAmount().subtract(parent.getTrueUpAmount()).setScale(2, RoundingMode.HALF_UP);
        return persistAssessment(verifiedTenant, principal, parent.getSubscriptionId(), parent.getContractId(),
                parent.getMetricCode(), request.assessmentDate(), evidence, result,
                parent.getId(), request.correctionApprovalRef().trim(), delta);
    }

    /**
     * Read-only DRG-569 OQ9 dry-run preview of a capacity true-up assessment. Loads tenant-scoped
     * observations and evaluates policy deterministically with zero assessment writes and zero audit writes.
     */
    @Transactional(readOnly = true)
    public CapacityTrueUpPreviewDto previewTrueUp(UUID tenantId, EvaluateTrueUpRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        if (request == null) {
            throw UsageRatingException.invalidInput("true-up request is required");
        }
        String subscriptionId = requireText(request.subscriptionId(), "subscriptionId");
        String metricCode = requireText(request.metricCode(), "metricCode");
        String currencyCode = requireText(request.currencyCode(), "currencyCode");
        String contractId = trimToNull(request.contractId());

        TrueUpSnapshotEvidence evidence = requireEligibleSnapshot(
                verifiedTenant, request.snapshotId(), subscriptionId, metricCode, contractId);
        CapacityTrueUpResult result = priceSnapshot(
                verifiedTenant, subscriptionId, contractId, metricCode, currencyCode,
                request.contractedEntitlement(), request.assessmentDate(),
                request.candidatePolicies(), evidence);

        return new CapacityTrueUpPreviewDto(
                verifiedTenant,
                subscriptionId,
                contractId,
                metricCode,
                result.currencyCode(),
                request.assessmentDate(),
                result.outcome(),
                result.winningScope(),
                result.winningPolicyId(),
                result.winningPolicyVersion(),
                result.aggregation(),
                result.measuredUsage(),
                result.contractedEntitlement(),
                result.toleranceThreshold(),
                result.rawExceedance(),
                result.roundedOverageUnits(),
                result.packSize(),
                result.overageRateMode(),
                result.overageUnitRate(),
                result.overageMultiplier(),
                result.licenceAmount(),
                result.backdatingRule(),
                result.excessCoreMonths(),
                result.backdatingAmount(),
                result.trueDownRule(),
                result.carryForwardShortfall(),
                result.trueUpAmount(),
                true,
                result.traceDigest(),
                evidence.snapshotId(),
                evidence.contentHash());
    }

    /** Returns one rated usage period strictly within the caller's tenant (cross-tenant returns 404). */
    @Transactional(readOnly = true)
    public RatedUsagePeriodDto getRatedPeriod(UUID tenantId, UUID id) {
        UUID verifiedTenant = requireTenant(tenantId);
        RatedUsagePeriod entity = ratedPeriodRepository.findByIdAndTenantId(id, verifiedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("RatedUsagePeriod", String.valueOf(id)));
        return toRatedDto(entity, List.of());
    }

    /** Returns a tenant-scoped summary of ingested usage, rated periods, and true-up assessments. */
    @Transactional(readOnly = true)
    public UsageSummaryDto getUsageSummary(UUID tenantId, String subscriptionId, String metricCode) {
        UUID verifiedTenant = requireTenant(tenantId);
        String sub = requireText(subscriptionId, "subscriptionId");
        String metric = trimToNull(metricCode);

        List<UsageRecord> records = metric != null
                ? usageRecordRepository.findByTenantIdAndSubscriptionIdAndMetricCodeOrderByWindowStartAscIdAsc(
                        verifiedTenant, sub, metric)
                : usageRecordRepository.findByTenantIdAndSubscriptionIdOrderByWindowStartAscIdAsc(
                        verifiedTenant, sub);

        BigDecimal totalQuantity = records.stream()
                .map(usageRecord -> usageRecord.getQuantity())
                .reduce(BigDecimal.ZERO, (left, right) -> left.add(right))
                .setScale(4, RoundingMode.HALF_UP);

        List<RatedUsagePeriodDto> ratedPeriods = (metric != null
                ? ratedPeriodRepository.findByTenantIdAndSubscriptionIdAndMetricCodeOrderByBillingPeriodStartAscIdAsc(
                        verifiedTenant, sub, metric)
                : ratedPeriodRepository.findByTenantIdAndSubscriptionIdOrderByBillingPeriodStartAscIdAsc(
                        verifiedTenant, sub))
                .stream()
                .map(r -> toRatedDto(r, List.of()))
                .toList();

        List<CapacityTrueUpAssessmentDto> assessments = (metric != null
                ? trueUpRepository.findByTenantIdAndSubscriptionIdAndMetricCodeOrderByAssessmentDateDescAssessedAtDesc(
                        verifiedTenant, sub, metric)
                : trueUpRepository.findByTenantIdAndSubscriptionIdOrderByAssessmentDateDescAssessedAtDesc(
                        verifiedTenant, sub))
                .stream()
                .map(UsageRatingPersistenceService::toTrueUpDto)
                .toList();

        return new UsageSummaryDto(
                verifiedTenant,
                sub,
                metric,
                records.size(),
                totalQuantity,
                ratedPeriods,
                assessments);
    }

    private static UsageObservation toObservation(UsageRecord r) {
        return new UsageObservation(
                r.getId(),
                r.getQuantity(),
                r.getWindowStart(),
                r.getWindowEnd(),
                r.isLateArrival());
    }

    private static RatedUsagePeriodDto toRatedDto(RatedUsagePeriod entity, List<RatedTierSlice> slices) {
        return new RatedUsagePeriodDto(
                entity.getId(),
                entity.getTenantId(),
                entity.getSubscriptionId(),
                entity.getContractId(),
                entity.getMetricCode(),
                entity.getBillingPeriodStart(),
                entity.getBillingPeriodEnd(),
                entity.getTotalQuantity(),
                entity.getIncludedRecordCount(),
                entity.getExcludedLateCount(),
                entity.getRatedAmount(),
                entity.getEffectiveUnitRate(),
                entity.getCurrencyCode(),
                entity.getTierModel(),
                entity.getRateScheduleUuid(),
                entity.getRateScheduleVersion(),
                entity.isFrozen(),
                slices,
                entity.getTraceDigest(),
                entity.getAuditEntryHash(),
                entity.getRatedAt(),
                entity.getRatedBy(),
                entity.getRoundingPolicyVersion() == null
                        ? UsagePeriodRateCalculator.DEFAULT_ROUNDING_POLICY_VERSION
                        : entity.getRoundingPolicyVersion());
    }

    private static CapacityTrueUpAssessmentDto toTrueUpDto(CapacityTrueUpAssessment entity) {
        return new CapacityTrueUpAssessmentDto(
                entity.getId(),
                entity.getTenantId(),
                entity.getSubscriptionId(),
                entity.getContractId(),
                entity.getMetricCode(),
                entity.getCurrencyCode(),
                entity.getAssessmentDate(),
                entity.getOutcome(),
                entity.getWinningScope(),
                entity.getWinningPolicyId(),
                entity.getWinningPolicyVersion(),
                entity.getAggregation(),
                entity.getMeasuredUsage(),
                entity.getContractedEntitlement(),
                entity.getToleranceThreshold(),
                entity.getRawExceedance(),
                entity.getRoundedOverageUnits(),
                entity.getPackSize(),
                entity.getOverageUnitRate(),
                entity.getTrueUpAmount(),
                entity.getBackdatingRule(),
                entity.getTrueDownRule(),
                entity.isSnapshotFrozen(),
                entity.getTraceDigest(),
                entity.getAuditEntryHash(),
                entity.getAssessedAt(),
                entity.getAssessedBy(),
                entity.getOverageRateMode(),
                entity.getOverageMultiplier(),
                entity.getLicenceAmount(),
                entity.getExcessCoreMonths(),
                entity.getBackdatingAmount(),
                entity.getCarryForwardShortfall(),
                entity.getSnapshotId(),
                entity.getSnapshotContentHash(),
                entity.getParentAssessmentId(),
                entity.getCorrectionApprovalRef(),
                entity.getDeltaAmount());
    }

    private TrueUpSnapshotEvidence requireEligibleSnapshot(
            UUID tenantId, UUID snapshotId, String subscriptionId, String metricCode, String contractId) {
        if (snapshotEvidenceLoader == null) {
            throw UsageRatingException.invalidInput("snapshot evidence loader is required");
        }
        return snapshotEvidenceLoader.requireEligible(tenantId, snapshotId, subscriptionId, metricCode, contractId);
    }

    private CapacityTrueUpResult priceSnapshot(
            UUID tenantId,
            String subscriptionId,
            String contractId,
            String metricCode,
            String currencyCode,
            BigDecimal entitlement,
            LocalDate assessmentDate,
            List<TrueUpPolicyRule> candidatePolicies,
            TrueUpSnapshotEvidence evidence) {
        boolean cliff = storedCliff(tenantId, evidence);
        List<TrueUpPolicyRule> policies = candidatePolicies == null ? List.of() : candidatePolicies;
        if (!cliff) {
            for (TrueUpPolicyRule rule : policies) {
                if (rule != null && rule.backdatingRule() != null && rule.backdatingRule() != BackdatingRule.NONE) {
                    throw UsageRatingException.invalidInput(
                            "New excess-only terms disallow backdating without stored signed cliff terms");
                }
                if (rule != null && rule.trueDownRule() == TrueDownRule.ALLOWED) {
                    throw UsageRatingException.invalidInput(
                            "New excess-only terms disallow automatic credits without stored signed cliff terms");
                }
            }
        }
        List<UsageObservation> observations = evidence.readings().stream()
                .map(TrueUpSnapshotEvidence.PinnedReading::toObservation)
                .toList();
        CapacityTrueUpInput input = new CapacityTrueUpInput(
                tenantId,
                subscriptionId,
                contractId,
                metricCode,
                currencyCode,
                entitlement,
                assessmentDate,
                observations,
                policies,
                false);
        return cliff
                ? CapacityTrueUpPolicyCalculator.evaluate(input)
                : CapacityTrueUpPolicyCalculator.evaluateNewTerms(input);
    }

    private boolean storedCliff(UUID tenantId, TrueUpSnapshotEvidence evidence) {
        if (storedTermsLookup == null) {
            return false;
        }
        Optional<StoredTrueUpTerms> stored = storedTermsLookup.findForSnapshot(tenantId, evidence.snapshotId());
        if (stored.isEmpty()) {
            return false;
        }
        StoredTrueUpTerms terms = stored.get();
        if (terms.snapshotHash() != null && evidence.contentHash() != null
                && !terms.snapshotHash().equals(evidence.contentHash())) {
            throw UsageRatingException.invalidInput(
                    "Stored true-up terms hash does not match the frozen snapshot");
        }
        if (terms.pricingMode() == TrueUpPricingMode.CLIFF) {
            if (terms.signedExceptionRef() == null || terms.signedExceptionRef().isBlank()) {
                throw UsageRatingException.invalidInput(
                        "Stored CLIFF terms require a signed exception reference");
            }
            return true;
        }
        return false;
    }

    private void requireCorrectionPreservesOriginalEvidence(
            TrueUpSnapshotEvidence original, TrueUpSnapshotEvidence corrected) {
        if (original.windowStart() == null || original.windowEnd() == null
                || !original.windowStart().equals(corrected.windowStart())
                || !original.windowEnd().equals(corrected.windowEnd())
                || !original.subscriptionId().equals(corrected.subscriptionId())
                || !original.metricCode().equals(corrected.metricCode())) {
            throw UsageRatingException.invalidInput(
                    "Corrected snapshot must keep the original measurement window and scope");
        }
        var originalIds = original.readings().stream()
                .map(TrueUpSnapshotEvidence.PinnedReading::usageRecordId)
                .collect(java.util.stream.Collectors.toSet());
        var correctedIds = corrected.readings().stream()
                .map(TrueUpSnapshotEvidence.PinnedReading::usageRecordId)
                .collect(java.util.stream.Collectors.toSet());
        var superseded = corrected.readings().stream()
                .map(TrueUpSnapshotEvidence.PinnedReading::supersedesRecordId)
                .filter(id -> id != null)
                .collect(java.util.stream.Collectors.toSet());
        boolean preserved = originalIds.stream().allMatch(id -> correctedIds.contains(id) || superseded.contains(id));
        boolean supersedesOriginal = superseded.stream().anyMatch(originalIds::contains);
        if (!preserved || !supersedesOriginal) {
            throw UsageRatingException.invalidInput(
                    "Corrected snapshot must retain or replace every original attested reading");
        }
    }

    private CapacityTrueUpAssessmentDto persistAssessment(
            UUID tenantId,
            String principal,
            String subscriptionId,
            String contractId,
            String metricCode,
            LocalDate assessmentDate,
            TrueUpSnapshotEvidence evidence,
            CapacityTrueUpResult result,
            UUID parentAssessmentId,
            String correctionApprovalRef,
            BigDecimal deltaAmount) {
        UUID assessmentId = UUID.randomUUID();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        String auditDetails = "sub=" + subscriptionId
                + ";metric=" + metricCode
                + ";date=" + assessmentDate
                + ";snapshotId=" + evidence.snapshotId()
                + ";snapshotHash=" + evidence.contentHash()
                + ";outcome=" + result.outcome()
                + ";scope=" + result.winningScope()
                + ";measured=" + result.measuredUsage().toPlainString()
                + ";rateMode=" + result.overageRateMode()
                + ";licenceAmount=" + result.licenceAmount().toPlainString()
                + ";backdatingAmount=" + result.backdatingAmount().toPlainString()
                + ";carryForwardShortfall=" + result.carryForwardShortfall().toPlainString()
                + ";trueUpAmount=" + result.trueUpAmount().toPlainString()
                + ";currency=" + result.currencyCode()
                + ";traceDigest=" + result.traceDigest();

        AuditEntryDto auditEntry = auditTrailService.append(new AppendAuditEntryCommand(
                tenantId.toString(),
                "CapacityTrueUpAssessment",
                assessmentId.toString(),
                principal,
                AUDIT_ACTION_TRUEUP,
                auditDetails,
                now));

        CapacityTrueUpAssessment entity = CapacityTrueUpAssessment.builder()
                .id(assessmentId)
                .tenantId(tenantId)
                .subscriptionId(subscriptionId)
                .contractId(contractId)
                .metricCode(metricCode)
                .currencyCode(result.currencyCode())
                .assessmentDate(assessmentDate)
                .outcome(result.outcome())
                .winningScope(result.winningScope())
                .winningPolicyId(result.winningPolicyId())
                .winningPolicyVersion(result.winningPolicyVersion())
                .aggregation(result.aggregation())
                .measuredUsage(result.measuredUsage())
                .contractedEntitlement(result.contractedEntitlement())
                .toleranceThreshold(result.toleranceThreshold())
                .rawExceedance(result.rawExceedance())
                .roundedOverageUnits(result.roundedOverageUnits())
                .packSize(result.packSize())
                .overageUnitRate(result.overageUnitRate())
                .overageRateMode(result.overageRateMode())
                .overageMultiplier(result.overageMultiplier())
                .licenceAmount(result.licenceAmount())
                .excessCoreMonths(result.excessCoreMonths())
                .backdatingAmount(result.backdatingAmount())
                .carryForwardShortfall(result.carryForwardShortfall())
                .trueUpAmount(result.trueUpAmount())
                .backdatingRule(result.backdatingRule())
                .trueDownRule(result.trueDownRule())
                .snapshotFrozen(true)
                .snapshotId(evidence.snapshotId())
                .snapshotContentHash(evidence.contentHash())
                .windowStart(evidence.windowStart())
                .windowEnd(evidence.windowEnd())
                .parentAssessmentId(parentAssessmentId)
                .correctionApprovalRef(correctionApprovalRef)
                .deltaAmount(deltaAmount)
                .traceDigest(result.traceDigest())
                .auditEntryHash(auditEntry.getEntryHash())
                .assessedAt(now)
                .assessedBy(principal)
                .build();

        CapacityTrueUpAssessment saved = trueUpRepository.saveAndFlush(entity);
        log.info("Evaluated capacity true-up {} (tenant={}, sub={}, metric={}, snapshot={}, outcome={}, amount={} {}, auditHash={})",
                saved.getId(), tenantId, subscriptionId, metricCode, evidence.snapshotId(),
                saved.getOutcome(), saved.getTrueUpAmount(), saved.getCurrencyCode(), saved.getAuditEntryHash());
        return toTrueUpDto(saved);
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
}
