package com.opencrm.contract.usage.persistence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.A4AssessmentRecord;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.A4AssessmentState;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ReviewHoldReason;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ReviewHoldRecord;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ServerMeterReading;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ServerMeterSnapshot;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import com.opencrm.contract.usage.rating.CapacityTrueUpInput;
import com.opencrm.contract.usage.rating.CapacityTrueUpPolicyCalculator;
import com.opencrm.contract.usage.rating.CapacityTrueUpResult;
import com.opencrm.contract.usage.rating.TrueUpPolicyResolver;
import com.opencrm.contract.usage.rating.TrueUpPolicyResolver.PolicyFieldOverride;
import com.opencrm.contract.usage.rating.TrueUpPolicyResolver.ResolvedTrueUpPolicy;
import com.opencrm.contract.usage.rating.TrueUpPricingMode;
import com.opencrm.contract.usage.rating.UsageObservation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * DRG-1034 (Pricing A4 / F6: T09..T12) &amp; DRG-570 server-authoritative capacity true-up service.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Only server-recorded {@code FROZEN} snapshots composed strictly of {@code ATTESTED} readings with
 *       valid SHA-256 digest and complete window coverage are eligible for first assessment.</li>
 *   <li>Disputed, incomplete, or unattested windows route to {@link A4AssessmentState#REVIEW_REQUIRED}
 *       with explicit {@link ReviewHoldReason} and {@code amount = null} — never a clean {@code $0}.</li>
 *   <li>Default new contract terms use {@link TrueUpPricingMode#EXCESS_ONLY}; signed {@link TrueUpPricingMode#CLIFF}
 *       exceptions require a non-blank {@code signedExceptionRef}.</li>
 *   <li>Idempotent retries on finalized assessments return the exact saved assessment ID &amp; amount
 *       with {@code idempotentReplay = true} and zero duplicate charge.</li>
 *   <li>Closed periods NEVER display as a fresh {@code $0}; querying or submitting another snapshot for a closed
 *       window returns the recorded finalized state, amount, snapshot ID, and digest.</li>
 *   <li>Finalized assessments disallow in-place recalculation ({@code 409 ASSESSMENT_FINALIZED_IMMUTABLE});
 *       authorized corrections create a linked {@link A4AssessmentState#CORRECTION_PROPOSED} revision
 *       ({@code parentAssessmentId}, {@code deltaAmount}) leaving the original assessment &amp; evidence immutable.</li>
 * </ul>
 * </p>
 */
@Service
public class CapacityTrueUpA4Service {

    public static final String ASSESSMENT_FINALIZED_IMMUTABLE = "ASSESSMENT_FINALIZED_IMMUTABLE";
    public static final String UNAUTHORIZED_CORRECTION = "UNAUTHORIZED_CORRECTION";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";

    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private final ObjectProvider<CapacityTrueUpA4Repository> repositoryProvider;
    private final ObjectProvider<TrueUpSnapshotEvidenceLoader> evidenceLoaderProvider;
    private final Clock clock;

    // Server-side authoritative stores (used directly in Docker-less unit tests and backed by V1_45 JDBC when available)
    private final Map<String, ServerMeterSnapshot> serverSnapshots = new ConcurrentHashMap<>();
    private final Map<String, A4AssessmentRecord> memBySnapshot = new ConcurrentHashMap<>();
    private final Map<String, A4AssessmentRecord> memById = new ConcurrentHashMap<>();
    private final Map<String, A4AssessmentRecord> memFinalizedByWindow = new ConcurrentHashMap<>();
    private final Map<String, List<A4AssessmentRecord>> memRevisionsByParent = new ConcurrentHashMap<>();
    private final List<ReviewHoldRecord> memReviewHolds = new ArrayList<>();

    @Autowired
    public CapacityTrueUpA4Service(
            ObjectProvider<CapacityTrueUpA4Repository> repositoryProvider,
            ObjectProvider<TrueUpSnapshotEvidenceLoader> evidenceLoaderProvider) {
        this(repositoryProvider, evidenceLoaderProvider, Clock.systemUTC());
    }

    CapacityTrueUpA4Service(ObjectProvider<CapacityTrueUpA4Repository> repositoryProvider) {
        this(repositoryProvider, null, Clock.systemUTC());
    }

    CapacityTrueUpA4Service(ObjectProvider<CapacityTrueUpA4Repository> repositoryProvider, Clock clock) {
        this(repositoryProvider, null, clock);
    }

    CapacityTrueUpA4Service(
            ObjectProvider<CapacityTrueUpA4Repository> repositoryProvider,
            ObjectProvider<TrueUpSnapshotEvidenceLoader> evidenceLoaderProvider,
            Clock clock) {
        this.repositoryProvider = repositoryProvider;
        this.evidenceLoaderProvider = evidenceLoaderProvider;
        this.clock = clock;
    }

    /** Registers a server-authoritative frozen/attested meter snapshot record. */
    public void registerServerSnapshot(ServerMeterSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "ServerMeterSnapshot is required");
        serverSnapshots.put(key(snapshot.tenantId(), snapshot.snapshotId()), snapshot);
    }

    /**
     * T09, T10, T12 &amp; DRG-570: Evaluates a server-side snapshot for first true-up assessment.
     * Returns idempotent replay on identical finalized retry, explicit {@code REVIEW_REQUIRED} on
     * disputed/incomplete/unattested windows, or {@code CLOSED_PERIOD_ALREADY_FINALIZED} carrying the
     * recorded finalized assessment if another snapshot attempts to re-open a closed window.
     */
    public synchronized A4AssessmentRecord assessFirstPeriod(
            UUID tenantId,
            UUID snapshotId,
            String actor,
            BigDecimal entitlement,
            String currency,
            LocalDate assessmentDate,
            List<PolicyFieldOverride> policyLayers,
            boolean newContractTerms) {
        requireTenant(tenantId);
        String verifiedActor = requireActor(actor);

        // Idempotent retry on already finalized snapshot -> exact same assessment ID & amount, 0 new charge (T10)
        Optional<A4AssessmentRecord> existingForSnapshot = findBySnapshot(tenantId, snapshotId);
        if (existingForSnapshot.isPresent()) {
            return asIdempotentReplay(existingForSnapshot.get());
        }

        ServerMeterSnapshot snapshot = requireServerSnapshot(tenantId, snapshotId);

        // DRG-570: Server-derived snapshot eligibility & review hold checks (NEVER assess as $0)
        Optional<ReviewHoldReason> holdReason = validateSnapshotEligibility(snapshot);
        if (holdReason.isPresent()) {
            return recordReviewHold(snapshot, holdReason.get(),
                    "Snapshot " + snapshotId + " failed eligibility check: " + holdReason.get(), verifiedActor);
        }

        // T12: Closed-period non-$0 guard — if this measurement window is already finalized, return recorded state/amount/hash
        Optional<A4AssessmentRecord> closedExisting = findFinalizedByWindow(
                tenantId, snapshot.contractId(), snapshot.subscriptionId(), snapshot.metricCode(),
                snapshot.windowStart(), snapshot.windowEnd());
        if (closedExisting.isPresent()) {
            A4AssessmentRecord prev = closedExisting.get();
            return new A4AssessmentRecord(
                    prev.assessmentId(), prev.tenantId(), prev.snapshotId(), prev.snapshotDigest(),
                    prev.contractId(), prev.subscriptionId(), prev.metricCode(),
                    prev.windowStart(), prev.windowEnd(),
                    A4AssessmentState.CLOSED_PERIOD_ALREADY_FINALIZED, ReviewHoldReason.NONE, true,
                    prev.outcome(), prev.pricingMode(), prev.signedExceptionRef(), prev.policyVersion(),
                    prev.fieldSources(), prev.aggregation(), prev.roundingRule(),
                    prev.entitlement(), prev.tolerancePct(), prev.toleranceThreshold(),
                    prev.peak(), prev.rawExcess(), prev.packSize(), prev.billedPacks(), prev.billedUnits(),
                    prev.unitRate(), prev.licenceAmount(), prev.backdatingAmount(), prev.carryForwardShortfall(),
                    prev.amount(), prev.currency(), null, null, null, prev.traceDigest(),
                    prev.assessedBy(), prev.assessedAt(),
                    prev.assessmentId(), prev.amount(), prev.snapshotDigest());
        }

        ResolvedTrueUpPolicy resolved = TrueUpPolicyResolver.resolvePerField(policyLayers, newContractTerms);
        LocalDate effectiveDate = assessmentDate != null
                ? assessmentDate
                : snapshot.windowEnd().minusNanos(1).atZone(ZoneOffset.UTC).toLocalDate();

        List<UsageObservation> observations = toObservations(snapshot.readings());
        CapacityTrueUpInput calcInput = new CapacityTrueUpInput(
                tenantId, snapshot.subscriptionId(), snapshot.contractId().toString(), snapshot.metricCode(),
                currency.toUpperCase(), entitlement, effectiveDate, observations,
                List.of(resolved.effectiveRule()), false);

        CapacityTrueUpResult calc = resolved.pricingMode() == TrueUpPricingMode.CLIFF
                ? CapacityTrueUpPolicyCalculator.evaluate(calcInput)
                : CapacityTrueUpPolicyCalculator.evaluateNewTerms(calcInput);

        BigDecimal billedPacks = calc.roundedOverageUnits()
                .divide(calc.packSize(), 0, RoundingMode.HALF_UP);

        A4AssessmentRecord finalized = new A4AssessmentRecord(
                UUID.randomUUID(),
                tenantId,
                snapshot.snapshotId(),
                snapshot.snapshotDigest(),
                snapshot.contractId(),
                snapshot.subscriptionId(),
                snapshot.metricCode(),
                snapshot.windowStart(),
                snapshot.windowEnd(),
                A4AssessmentState.FINALIZED,
                ReviewHoldReason.NONE,
                false,
                calc.outcome(),
                resolved.pricingMode(),
                resolved.signedExceptionRef(),
                resolved.effectiveRule().policyVersion(),
                resolved.fieldSources(),
                resolved.effectiveRule().aggregation(),
                resolved.roundingRule(),
                calc.contractedEntitlement(),
                resolved.effectiveRule().tolerancePct(),
                calc.toleranceThreshold(),
                calc.measuredUsage(),
                calc.rawExceedance(),
                calc.packSize(),
                billedPacks,
                calc.roundedOverageUnits(),
                calc.overageUnitRate(),
                calc.licenceAmount(),
                calc.backdatingAmount(),
                calc.carryForwardShortfall(),
                calc.trueUpAmount(),
                calc.currencyCode(),
                null,
                null,
                null,
                calc.traceDigest(),
                verifiedActor,
                clock.instant(),
                null,
                null,
                null);

        persistAssessment(finalized);
        return finalized;
    }

    /**
     * DRG-570 / T10: Finalized assessments strictly disallow recalculation in place.
     */
    public void attemptInPlaceRecalculation(UUID tenantId, UUID assessmentId) {
        requireTenant(tenantId);
        A4AssessmentRecord existing = findById(tenantId, assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("TrueUpA4Assessment", assessmentId.toString()));
        throw new BusinessException(
                "Finalized true-up assessment " + existing.assessmentId()
                        + " is immutable and cannot be recalculated in place; submit an authorized linked correction revision",
                HttpStatus.CONFLICT, ASSESSMENT_FINALIZED_IMMUTABLE);
    }

    /**
     * T11: Submits an authorized correction revision linked to an immutable finalized parent assessment,
     * computing {@code deltaAmount = correctedAmount - parentAmount} (e.g. {@code -$640.00}) while
     * preserving the original assessment and original snapshot evidence 100% immutable and intact.
     */
    public synchronized A4AssessmentRecord submitAuthorizedCorrection(
            UUID tenantId,
            UUID parentAssessmentId,
            UUID correctedSnapshotId,
            String correctionApprovalRef,
            String approverActor,
            String actor,
            BigDecimal entitlement,
            String currency,
            LocalDate assessmentDate,
            List<PolicyFieldOverride> policyLayers,
            boolean newContractTerms) {
        requireTenant(tenantId);
        String verifiedActor = requireActor(actor);
        A4AssessmentRecord parent = findById(tenantId, parentAssessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("TrueUpA4Assessment", parentAssessmentId.toString()));
        ServerMeterSnapshot correctedSnapshot = requireServerSnapshot(tenantId, correctedSnapshotId);

        // Require explicit independent authorization (reject missing approval ref or self-approval!)
        if (correctionApprovalRef == null || correctionApprovalRef.isBlank()
                || approverActor == null || approverActor.isBlank()
                || approverActor.strip().equalsIgnoreCase(verifiedActor)) {
            recordReviewHold(correctedSnapshot, ReviewHoldReason.UNAUTHORIZED_CORRECTION_HOLD,
                    "Correction requires explicit non-blank approval reference and independent approver", verifiedActor);
            throw new BusinessException(
                    "Authorized correction requires non-blank correctionApprovalRef and an independent approver",
                    HttpStatus.FORBIDDEN, UNAUTHORIZED_CORRECTION);
        }

        // Idempotent replay on already-proposed correction snapshot
        Optional<A4AssessmentRecord> existingRevision = findBySnapshot(tenantId, correctedSnapshotId);
        if (existingRevision.isPresent()) {
            return asIdempotentReplay(existingRevision.get());
        }

        Optional<ReviewHoldReason> holdReason = validateSnapshotEligibility(correctedSnapshot);
        if (holdReason.isPresent()) {
            return recordReviewHold(correctedSnapshot, holdReason.get(),
                    "Corrected snapshot " + correctedSnapshotId + " failed eligibility check: " + holdReason.get(),
                    verifiedActor);
        }

        ServerMeterSnapshot originalSnapshot = requireServerSnapshot(tenantId, parent.snapshotId());
        if (!correctedSnapshot.windowStart().equals(originalSnapshot.windowStart())
                || !correctedSnapshot.windowEnd().equals(originalSnapshot.windowEnd())
                || !correctedSnapshot.subscriptionId().equals(originalSnapshot.subscriptionId())
                || !correctedSnapshot.metricCode().equals(originalSnapshot.metricCode())) {
            return recordReviewHold(correctedSnapshot, ReviewHoldReason.INCOMPLETE_WINDOW_HOLD,
                    "Corrected snapshot must keep the original measurement window and scope", verifiedActor);
        }
        Set<UUID> originalReadingIds = originalSnapshot.readings().stream()
                .map(ServerMeterReading::readingId)
                .collect(Collectors.toSet());
        Set<UUID> correctedIds = correctedSnapshot.readings().stream()
                .map(ServerMeterReading::readingId)
                .collect(Collectors.toSet());
        Set<UUID> superseded = correctedSnapshot.readings().stream()
                .map(ServerMeterReading::supersedesReadingId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        boolean preserved = originalReadingIds.stream()
                .allMatch(id -> correctedIds.contains(id) || superseded.contains(id));
        boolean supersedesOriginal = superseded.stream().anyMatch(originalReadingIds::contains);
        if (!preserved || !supersedesOriginal) {
            return recordReviewHold(correctedSnapshot, ReviewHoldReason.UNATTESTED_SNAPSHOT_HOLD,
                    "Corrected snapshot must retain or replace every original attested reading",
                    verifiedActor);
        }

        ResolvedTrueUpPolicy resolved = TrueUpPolicyResolver.resolvePerField(policyLayers, newContractTerms);
        LocalDate effectiveDate = assessmentDate != null
                ? assessmentDate
                : correctedSnapshot.windowEnd().minusNanos(1).atZone(ZoneOffset.UTC).toLocalDate();

        CapacityTrueUpInput calcInput = new CapacityTrueUpInput(
                tenantId, correctedSnapshot.subscriptionId(), correctedSnapshot.contractId().toString(),
                correctedSnapshot.metricCode(), currency.toUpperCase(), entitlement, effectiveDate,
                toObservations(correctedSnapshot.readings()), List.of(resolved.effectiveRule()), false);

        CapacityTrueUpResult calc = resolved.pricingMode() == TrueUpPricingMode.CLIFF
                ? CapacityTrueUpPolicyCalculator.evaluate(calcInput)
                : CapacityTrueUpPolicyCalculator.evaluateNewTerms(calcInput);

        BigDecimal billedPacks = calc.roundedOverageUnits().divide(calc.packSize(), 0, RoundingMode.HALF_UP);
        BigDecimal deltaAmount = calc.trueUpAmount().subtract(parent.amount()).setScale(2, RoundingMode.HALF_UP);

        A4AssessmentRecord revision = new A4AssessmentRecord(
                UUID.randomUUID(),
                tenantId,
                correctedSnapshot.snapshotId(),
                correctedSnapshot.snapshotDigest(),
                correctedSnapshot.contractId(),
                correctedSnapshot.subscriptionId(),
                correctedSnapshot.metricCode(),
                correctedSnapshot.windowStart(),
                correctedSnapshot.windowEnd(),
                A4AssessmentState.CORRECTION_PROPOSED,
                ReviewHoldReason.NONE,
                false,
                calc.outcome(),
                resolved.pricingMode(),
                resolved.signedExceptionRef(),
                resolved.effectiveRule().policyVersion(),
                resolved.fieldSources(),
                resolved.effectiveRule().aggregation(),
                resolved.roundingRule(),
                calc.contractedEntitlement(),
                resolved.effectiveRule().tolerancePct(),
                calc.toleranceThreshold(),
                calc.measuredUsage(),
                calc.rawExceedance(),
                calc.packSize(),
                billedPacks,
                calc.roundedOverageUnits(),
                calc.overageUnitRate(),
                calc.licenceAmount(),
                calc.backdatingAmount(),
                calc.carryForwardShortfall(),
                calc.trueUpAmount(),
                calc.currencyCode(),
                parent.assessmentId(),
                correctionApprovalRef.strip(),
                deltaAmount,
                calc.traceDigest(),
                verifiedActor,
                clock.instant(),
                null,
                null,
                null);

        persistAssessment(revision);
        return revision;
    }

    /**
     * T12: Reads the recorded finalized state of a closed period — NEVER returns a fresh {@code $0}.
     */
    public Optional<A4AssessmentRecord> getRecordedPeriodAssessment(
            UUID tenantId, UUID contractId, String subscriptionId, String metricCode,
            Instant windowStart, Instant windowEnd) {
        requireTenant(tenantId);
        return findFinalizedByWindow(tenantId, contractId, subscriptionId, metricCode, windowStart, windowEnd);
    }

    public A4AssessmentRecord getAssessmentById(UUID tenantId, UUID assessmentId) {
        requireTenant(tenantId);
        return findById(tenantId, assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("TrueUpA4Assessment", assessmentId.toString()));
    }

    public List<A4AssessmentRecord> listRevisions(UUID tenantId, UUID parentAssessmentId) {
        requireTenant(tenantId);
        CapacityTrueUpA4Repository repo = repo();
        if (repo != null) {
            return repo.findRevisions(tenantId, parentAssessmentId);
        }
        return List.copyOf(memRevisionsByParent.getOrDefault(key(tenantId, parentAssessmentId), List.of()));
    }

    public List<ReviewHoldRecord> listReviewHolds(UUID tenantId, UUID snapshotId) {
        requireTenant(tenantId);
        return memReviewHolds.stream()
                .filter(h -> h.tenantId().equals(tenantId) && h.snapshotId().equals(snapshotId))
                .toList();
    }

    private Optional<ReviewHoldReason> validateSnapshotEligibility(ServerMeterSnapshot snapshot) {
        if (snapshot.status() != TrueUpSnapshotStatus.FROZEN
                || snapshot.snapshotDigest() == null
                || !SHA256_HEX.matcher(snapshot.snapshotDigest()).matches()) {
            return Optional.of(ReviewHoldReason.UNATTESTED_SNAPSHOT_HOLD);
        }
        if (snapshot.hasOpenDispute()) {
            return Optional.of(ReviewHoldReason.DISPUTED_WINDOW_HOLD);
        }
        if (snapshot.readings().isEmpty()) {
            return Optional.of(ReviewHoldReason.INCOMPLETE_WINDOW_HOLD);
        }

        List<ServerMeterReading> sorted = new ArrayList<>(snapshot.readings());
        sorted.sort(Comparator.comparing(ServerMeterReading::windowStart).thenComparing(ServerMeterReading::readingId));

        Instant covered = snapshot.windowStart();
        for (ServerMeterReading r : sorted) {
            if (r.status() != MeterReadingStatus.ATTESTED
                    || r.payloadDigest() == null
                    || !SHA256_HEX.matcher(r.payloadDigest()).matches()
                    || (snapshot.metricUnit() != null && !snapshot.metricUnit().equalsIgnoreCase(r.unitOfMeasure()))) {
                return Optional.of(ReviewHoldReason.UNATTESTED_SNAPSHOT_HOLD);
            }
            if (r.windowStart() == null || r.windowEnd() == null
                    || r.windowStart().isBefore(snapshot.windowStart())
                    || r.windowEnd().isAfter(snapshot.windowEnd())
                    || r.windowStart().isAfter(covered)) {
                return Optional.of(ReviewHoldReason.INCOMPLETE_WINDOW_HOLD);
            }
            if (r.windowEnd().isAfter(covered)) {
                covered = r.windowEnd();
            }
        }
        if (!covered.equals(snapshot.windowEnd())) {
            return Optional.of(ReviewHoldReason.INCOMPLETE_WINDOW_HOLD);
        }
        return Optional.empty();
    }

    private A4AssessmentRecord recordReviewHold(
            ServerMeterSnapshot snapshot,
            ReviewHoldReason reason,
            String detail,
            String actor) {
        ReviewHoldRecord hold = new ReviewHoldRecord(
                UUID.randomUUID(), snapshot.tenantId(), snapshot.snapshotId(), snapshot.snapshotDigest(),
                reason, detail, actor, clock.instant());
        CapacityTrueUpA4Repository repo = repo();
        if (repo != null) {
            repo.insertReviewHold(hold);
        }
        memReviewHolds.add(hold);

        return new A4AssessmentRecord(
                null, snapshot.tenantId(), snapshot.snapshotId(), snapshot.snapshotDigest(),
                snapshot.contractId(), snapshot.subscriptionId(), snapshot.metricCode(),
                snapshot.windowStart(), snapshot.windowEnd(),
                A4AssessmentState.REVIEW_REQUIRED, reason, false,
                null, null, null, 0, Map.of(), null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                actor, clock.instant(), null, null, null);
    }

    private void persistAssessment(A4AssessmentRecord record) {
        CapacityTrueUpA4Repository repo = repo();
        if (repo != null) {
            repo.insertAssessment(record);
        }
        memBySnapshot.put(key(record.tenantId(), record.snapshotId()), record);
        memById.put(key(record.tenantId(), record.assessmentId()), record);
        if (record.parentAssessmentId() == null && record.state() == A4AssessmentState.FINALIZED) {
            memFinalizedByWindow.put(windowKey(record.tenantId(), record.contractId(), record.subscriptionId(),
                    record.metricCode(), record.windowStart(), record.windowEnd()), record);
        } else if (record.parentAssessmentId() != null) {
            memRevisionsByParent
                    .computeIfAbsent(key(record.tenantId(), record.parentAssessmentId()), k -> new ArrayList<>())
                    .add(record);
        }
    }

    private Optional<A4AssessmentRecord> findBySnapshot(UUID tenantId, UUID snapshotId) {
        CapacityTrueUpA4Repository repo = repo();
        if (repo != null) {
            return repo.findBySnapshot(tenantId, snapshotId);
        }
        return Optional.ofNullable(memBySnapshot.get(key(tenantId, snapshotId)));
    }

    private Optional<A4AssessmentRecord> findById(UUID tenantId, UUID assessmentId) {
        CapacityTrueUpA4Repository repo = repo();
        if (repo != null) {
            return repo.findById(tenantId, assessmentId);
        }
        return Optional.ofNullable(memById.get(key(tenantId, assessmentId)));
    }

    private Optional<A4AssessmentRecord> findFinalizedByWindow(
            UUID tenantId, UUID contractId, String subscriptionId, String metricCode,
            Instant windowStart, Instant windowEnd) {
        CapacityTrueUpA4Repository repo = repo();
        if (repo != null) {
            return repo.findFinalizedByWindow(tenantId, contractId, subscriptionId, metricCode, windowStart, windowEnd);
        }
        return Optional.ofNullable(memFinalizedByWindow.get(
                windowKey(tenantId, contractId, subscriptionId, metricCode, windowStart, windowEnd)));
    }

    private ServerMeterSnapshot requireServerSnapshot(UUID tenantId, UUID snapshotId) {
        TrueUpSnapshotEvidenceLoader loader = evidenceLoaderProvider == null
                ? null
                : evidenceLoaderProvider.getIfAvailable();
        if (loader != null) {
            // Always reload persisted eligibility. Caching an OPEN snapshot would keep a later
            // freeze blocked until restart.
            return toServerSnapshot(loader.load(tenantId, snapshotId));
        }
        ServerMeterSnapshot found = serverSnapshots.get(key(tenantId, snapshotId));
        if (found != null) {
            return found;
        }
        throw new ResourceNotFoundException("TrueUpMeterSnapshot", snapshotId.toString());
    }

    private static ServerMeterSnapshot toServerSnapshot(TrueUpSnapshotEvidence evidence) {
        List<ServerMeterReading> readings = evidence.readings().stream()
                .map(reading -> new ServerMeterReading(
                        reading.usageRecordId(),
                        reading.pinnedQuantity(),
                        null,
                        reading.windowStart(),
                        reading.windowEnd(),
                        reading.pinnedStatus(),
                        reading.pinnedDigest(),
                        reading.lateArrival(),
                        reading.supersedesRecordId()))
                .toList();
        return new ServerMeterSnapshot(
                evidence.snapshotId(),
                evidence.tenantId(),
                evidence.contractId(),
                evidence.subscriptionId(),
                evidence.metricCode(),
                null,
                evidence.windowStart(),
                evidence.windowEnd(),
                evidence.status(),
                evidence.contentHash(),
                evidence.hasBlockingDispute(),
                readings);
    }

    private static A4AssessmentRecord asIdempotentReplay(A4AssessmentRecord r) {
        return new A4AssessmentRecord(
                r.assessmentId(), r.tenantId(), r.snapshotId(), r.snapshotDigest(),
                r.contractId(), r.subscriptionId(), r.metricCode(), r.windowStart(), r.windowEnd(),
                r.state(), r.reviewHoldReason(), true, r.outcome(), r.pricingMode(), r.signedExceptionRef(),
                r.policyVersion(), r.fieldSources(), r.aggregation(), r.roundingRule(),
                r.entitlement(), r.tolerancePct(), r.toleranceThreshold(),
                r.peak(), r.rawExcess(), r.packSize(), r.billedPacks(), r.billedUnits(), r.unitRate(),
                r.licenceAmount(), r.backdatingAmount(), r.carryForwardShortfall(), r.amount(), r.currency(),
                r.parentAssessmentId(), r.correctionApprovalRef(), r.deltaAmount(),
                r.traceDigest(), r.assessedBy(), r.assessedAt(),
                r.closedPeriodExistingAssessmentId(), r.closedPeriodExistingAmount(), r.closedPeriodExistingSnapshotDigest());
    }

    private static List<UsageObservation> toObservations(List<ServerMeterReading> readings) {
        return readings.stream()
                .map(r -> new UsageObservation(r.readingId(), r.quantity(), r.windowStart(), r.windowEnd(), r.lateArrival()))
                .toList();
    }

    private CapacityTrueUpA4Repository repo() {
        return repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
    }

    private static void requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("Verified tenant claim (tid) is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
    }

    private static String requireActor(String actor) {
        if (actor == null || actor.isBlank()) {
            throw new BusinessException("Verified principal actor is required", HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        return actor.strip();
    }

    private static String key(UUID tenantId, UUID id) {
        return tenantId + "|" + id;
    }

    private static String windowKey(
            UUID tenantId, UUID contractId, String subscriptionId, String metricCode,
            Instant windowStart, Instant windowEnd) {
        return tenantId + "|" + contractId + "|" + subscriptionId + "|" + metricCode + "|" + windowStart + "|" + windowEnd;
    }
}
