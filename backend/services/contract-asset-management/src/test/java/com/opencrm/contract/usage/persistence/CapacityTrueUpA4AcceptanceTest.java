package com.opencrm.contract.usage.persistence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.A4AssessmentRecord;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.A4AssessmentState;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ReviewHoldReason;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ServerMeterReading;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ServerMeterSnapshot;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import com.opencrm.contract.usage.rating.BackdatingRule;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.OverageRateMode;
import com.opencrm.contract.usage.rating.TrueDownRule;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPolicyResolver;
import com.opencrm.contract.usage.rating.TrueUpPolicyResolver.PolicyFieldOverride;
import com.opencrm.contract.usage.rating.TrueUpPolicyResolver.ResolvedTrueUpPolicy;
import com.opencrm.contract.usage.rating.TrueUpPolicyScope;
import com.opencrm.contract.usage.rating.TrueUpPricingMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-1034 (Pricing A4 / F6: T09, T10, T11, T12, AC-TU-1..6) &amp; DRG-570 (attested snapshot pinning,
 * disputed/incomplete window review holds, immutable original evidence on correction) acceptance tests.
 */
@Tag("unit")
@DisplayName("DRG-1034 & DRG-570 (Pricing A4): T09..T12 excess-only vs cliff, idempotent retry, linked -640 correction, closed-period & review holds")
class CapacityTrueUpA4AcceptanceTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant WIN_START = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant WIN_END = Instant.parse("2026-12-01T00:00:00Z");
    private static final LocalDate ASSESS_DATE = LocalDate.of(2026, 12, 1);
    private static final Instant FIXED_NOW = Instant.parse("2026-12-13T07:00:00Z");
    private static final BigDecimal ENTITLEMENT_100 = new BigDecimal("100");
    private static final BigDecimal RATE_40 = new BigDecimal("40.00");

    private CapacityTrueUpA4Service newService() {
        @SuppressWarnings("unchecked")
        ObjectProvider<CapacityTrueUpA4Repository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return new CapacityTrueUpA4Service(provider, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    private ServerMeterSnapshot snapshot(
            UUID snapshotId,
            UUID contractId,
            String subId,
            String digestChar,
            TrueUpSnapshotStatus status,
            boolean disputed,
            List<ServerMeterReading> readings) {
        return new ServerMeterSnapshot(
                snapshotId, TENANT, contractId, subId, "CORE", "cores",
                WIN_START, WIN_END, status, digestChar.repeat(64), disputed, readings);
    }

    private ServerMeterReading reading(
            UUID id, String qty, Instant start, Instant end, MeterReadingStatus status, UUID supersedes) {
        return new ServerMeterReading(
                id, new BigDecimal(qty), "cores", start, end, status, "a".repeat(64), false, supersedes);
    }

    private List<PolicyFieldOverride> excessOnlyTerms() {
        return List.of(new PolicyFieldOverride(
                UUID.randomUUID(), 2, TrueUpPolicyScope.AGREEMENT, "agr-new-2026",
                TrueUpPricingMode.EXCESS_ONLY, null, MeasurementAggregation.PEAK, Boolean.TRUE,
                9, new BigDecimal("5"), new BigDecimal("8"), RATE_40,
                BackdatingRule.NONE, TrueDownRule.NEVER, OverageRateMode.CONTRACTED, null, null, null));
    }

    private List<PolicyFieldOverride> signedCliffTerms() {
        return List.of(new PolicyFieldOverride(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, "agr-signed-cliff",
                TrueUpPricingMode.CLIFF, "SIGNED-MSA-CLIFF-2024", MeasurementAggregation.PEAK, Boolean.TRUE,
                9, new BigDecimal("5"), new BigDecimal("8"), RATE_40,
                BackdatingRule.NONE, TrueDownRule.NEVER, OverageRateMode.CONTRACTED, null, null, null));
    }

    @Test
    @DisplayName("T09: EXCESS_ONLY default — peak 105 yields WITHIN_TOLERANCE $0.00; peak 113 yields rawExcess=8, packs=1, billedUnits=8, charge=$320.00")
    void t09_excessOnlyWithinToleranceZeroAndAboveTolerance320() {
        CapacityTrueUpA4Service service = newService();

        // Peak 105 (exact tolerance boundary) -> WITHIN_TOLERANCE, $0.00
        UUID snap105Id = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                snap105Id, CONTRACT, "SUB-T09-A", "1", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "105", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));

        A4AssessmentRecord res105 = service.assessFirstPeriod(
                TENANT, snap105Id, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);

        assertThat(res105.state()).isEqualTo(A4AssessmentState.FINALIZED);
        assertThat(res105.outcome()).isEqualTo(TrueUpOutcome.WITHIN_TOLERANCE);
        assertThat(res105.pricingMode()).isEqualTo(TrueUpPricingMode.EXCESS_ONLY);
        assertThat(res105.peak()).isEqualByComparingTo("105");
        assertThat(res105.toleranceThreshold()).isEqualByComparingTo("105");
        assertThat(res105.rawExcess()).isEqualByComparingTo("0");
        assertThat(res105.billedPacks()).isEqualByComparingTo("0");
        assertThat(res105.billedUnits()).isEqualByComparingTo("0");
        assertThat(res105.amount()).isEqualByComparingTo("0.00");
        assertThat(res105.snapshotId()).isEqualTo(snap105Id);
        assertThat(res105.snapshotDigest()).isEqualTo("1".repeat(64));

        // Peak 113 -> rawExcess = 113 - 105 = 8 -> ceil(8 / 8) = 1 pack = 8 units -> $320.00
        UUID snap113Id = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                snap113Id, CONTRACT, "SUB-T09-B", "2", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "113", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));

        A4AssessmentRecord res113 = service.assessFirstPeriod(
                TENANT, snap113Id, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);

        assertThat(res113.state()).isEqualTo(A4AssessmentState.FINALIZED);
        assertThat(res113.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(res113.pricingMode()).isEqualTo(TrueUpPricingMode.EXCESS_ONLY);
        assertThat(res113.peak()).isEqualByComparingTo("113");
        assertThat(res113.toleranceThreshold()).isEqualByComparingTo("105");
        assertThat(res113.rawExcess()).isEqualByComparingTo("8");
        assertThat(res113.packSize()).isEqualByComparingTo("8");
        assertThat(res113.billedPacks()).isEqualByComparingTo("1");
        assertThat(res113.billedUnits()).isEqualByComparingTo("8");
        assertThat(res113.amount()).isEqualByComparingTo("320.00");
        assertThat(res113.fieldSources()).containsEntry("pricingMode", "AGREEMENT:agr-new-2026");
        assertThat(res113.snapshotId()).isEqualTo(snap113Id);
        assertThat(res113.snapshotDigest()).isEqualTo("2".repeat(64));
    }

    @Test
    @DisplayName("T10: signed CLIFF terms peak 113 charges $640.00 (2 packs / 16 units); identical retry returns exact same ID & $640.00 with zero new charge; in-place recalc rejected")
    void t10_signedCliff640IdempotentRetryAndInPlaceRecalcForbidden() {
        CapacityTrueUpA4Service service = newService();

        UUID snapId = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                snapId, CONTRACT, "SUB-T10", "3", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "113", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));

        A4AssessmentRecord first = service.assessFirstPeriod(
                TENANT, snapId, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, signedCliffTerms(), false);

        assertThat(first.state()).isEqualTo(A4AssessmentState.FINALIZED);
        assertThat(first.idempotentReplay()).isFalse();
        assertThat(first.pricingMode()).isEqualTo(TrueUpPricingMode.CLIFF);
        assertThat(first.signedExceptionRef()).isEqualTo("SIGNED-MSA-CLIFF-2024");
        assertThat(first.rawExcess()).isEqualByComparingTo("13");
        assertThat(first.billedPacks()).isEqualByComparingTo("2");
        assertThat(first.billedUnits()).isEqualByComparingTo("16");
        assertThat(first.amount()).isEqualByComparingTo("640.00");

        // Identical retry -> exact same assessment ID & $640.00, idempotentReplay=true
        A4AssessmentRecord retry = service.assessFirstPeriod(
                TENANT, snapId, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, signedCliffTerms(), false);
        assertThat(retry.assessmentId()).isEqualTo(first.assessmentId());
        assertThat(retry.amount()).isEqualByComparingTo("640.00");
        assertThat(retry.idempotentReplay()).isTrue();

        // In-place recalculation on finalized assessment MUST fail 409 ASSESSMENT_FINALIZED_IMMUTABLE
        assertThatThrownBy(() -> service.attemptInPlaceRecalculation(TENANT, first.assessmentId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(CapacityTrueUpA4Service.ASSESSMENT_FINALIZED_IMMUTABLE);
                });

        // CLIFF without signedExceptionRef MUST fail closed
        List<PolicyFieldOverride> unsignedCliff = List.of(new PolicyFieldOverride(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, "agr-unsigned",
                TrueUpPricingMode.CLIFF, null, MeasurementAggregation.PEAK, Boolean.TRUE,
                9, new BigDecimal("5"), new BigDecimal("8"), RATE_40,
                BackdatingRule.NONE, TrueDownRule.NEVER, OverageRateMode.CONTRACTED, null, null, null));
        UUID snapUnsigned = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                snapUnsigned, CONTRACT, "SUB-T10-UNSIGNED", "4", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "113", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));
        assertThatThrownBy(() -> service.assessFirstPeriod(
                TENANT, snapUnsigned, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, unsignedCliff, false))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(TrueUpPolicyResolver.SIGNED_EXCEPTION_REQUIRED_FOR_CLIFF));
    }

    @Test
    @DisplayName("T11: authorized correction from peak 113 to 104 creates linked -$640.00 revision while preserving immutable original $640.00 evidence")
    void t11_authorizedCorrectionCreatesLinkedMinus640RevisionAndPreservesOriginal() {
        CapacityTrueUpA4Service service = newService();

        UUID originalReadingId = UUID.randomUUID();
        UUID originalSnapId = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                originalSnapId, CONTRACT, "SUB-T11", "5", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(originalReadingId, "113", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));

        A4AssessmentRecord original = service.assessFirstPeriod(
                TENANT, originalSnapId, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, signedCliffTerms(), false);
        assertThat(original.amount()).isEqualByComparingTo("640.00");

        // Corrected attested snapshot (peak 104 superseding original reading)
        UUID correctedSnapId = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                correctedSnapId, CONTRACT, "SUB-T11", "6", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "104", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, originalReadingId))));

        // Unauthorized (missing approval ref or self-approval) MUST be rejected 403 UNAUTHORIZED_CORRECTION
        assertThatThrownBy(() -> service.submitAuthorizedCorrection(
                TENANT, original.assessmentId(), correctedSnapId, null, "finance-vp", "admin-1",
                ENTITLEMENT_100, "USD", ASSESS_DATE, signedCliffTerms(), false))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CapacityTrueUpA4Service.UNAUTHORIZED_CORRECTION));

        assertThatThrownBy(() -> service.submitAuthorizedCorrection(
                TENANT, original.assessmentId(), correctedSnapId, "FIN-CORR-1", "admin-1", "admin-1",
                ENTITLEMENT_100, "USD", ASSESS_DATE, signedCliffTerms(), false))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CapacityTrueUpA4Service.UNAUTHORIZED_CORRECTION));

        // Authorized correction -> linked CORRECTION_PROPOSED with -$640.00 delta
        A4AssessmentRecord revision = service.submitAuthorizedCorrection(
                TENANT, original.assessmentId(), correctedSnapId, "FIN-CORR-2026-09", "finance-vp", "admin-1",
                ENTITLEMENT_100, "USD", ASSESS_DATE, signedCliffTerms(), false);

        assertThat(revision.state()).isEqualTo(A4AssessmentState.CORRECTION_PROPOSED);
        assertThat(revision.parentAssessmentId()).isEqualTo(original.assessmentId());
        assertThat(revision.correctionApprovalRef()).isEqualTo("FIN-CORR-2026-09");
        assertThat(revision.snapshotId()).isEqualTo(correctedSnapId);
        assertThat(revision.snapshotDigest()).isEqualTo("6".repeat(64));
        assertThat(revision.peak()).isEqualByComparingTo("104");
        assertThat(revision.amount()).isEqualByComparingTo("0.00");
        assertThat(revision.deltaAmount()).isEqualByComparingTo("-640.00");

        // Original $640.00 assessment and snapshot evidence remain 100% immutable and intact
        A4AssessmentRecord reloadedOriginal = service.getAssessmentById(TENANT, original.assessmentId());
        assertThat(reloadedOriginal.state()).isEqualTo(A4AssessmentState.FINALIZED);
        assertThat(reloadedOriginal.amount()).isEqualByComparingTo("640.00");
        assertThat(reloadedOriginal.snapshotId()).isEqualTo(originalSnapId);
        assertThat(reloadedOriginal.snapshotDigest()).isEqualTo("5".repeat(64));
        assertThat(service.listRevisions(TENANT, original.assessmentId())).hasSize(1);
    }

    @Test
    @DisplayName("T12: closed period never displays as fresh $0; existing contract exceptions (AT_RENEWAL shortfall=4, FROM_WINDOW_START arrears=958.33) preserved")
    void t12_closedPeriodNonZeroGuardAndExistingContractExceptionsPreserved() {
        CapacityTrueUpA4Service service = newService();

        // Finalize period at $320.00
        UUID firstSnap = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                firstSnap, CONTRACT, "SUB-T12", "7", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "113", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));
        A4AssessmentRecord finalized = service.assessFirstPeriod(
                TENANT, firstSnap, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);
        assertThat(finalized.amount()).isEqualByComparingTo("320.00");

        // Another snapshot for the SAME closed window (peak 105) MUST NOT display as a fresh $0!
        UUID secondSnap = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                secondSnap, CONTRACT, "SUB-T12", "8", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "105", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));
        A4AssessmentRecord closedView = service.assessFirstPeriod(
                TENANT, secondSnap, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);

        assertThat(closedView.state()).isEqualTo(A4AssessmentState.CLOSED_PERIOD_ALREADY_FINALIZED);
        assertThat(closedView.closedPeriodExistingAssessmentId()).isEqualTo(finalized.assessmentId());
        assertThat(closedView.closedPeriodExistingAmount()).isEqualByComparingTo("320.00");
        assertThat(closedView.closedPeriodExistingSnapshotDigest()).isEqualTo("7".repeat(64));
        assertThat(closedView.amount()).isEqualByComparingTo("320.00");

        // Direct period lookup returns exact recorded finalized assessment
        assertThat(service.getRecordedPeriodAssessment(TENANT, CONTRACT, "SUB-T12", "CORE", WIN_START, WIN_END))
                .isPresent()
                .get()
                .satisfies(r -> {
                    assertThat(r.assessmentId()).isEqualTo(finalized.assessmentId());
                    assertThat(r.amount()).isEqualByComparingTo("320.00");
                });

        // Existing contract with signed AT_RENEWAL true-down: usage 96 -> carryForwardShortfall=4.0000, $0 credit
        UUID snap96 = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                snap96, CONTRACT, "SUB-T12-TD", "9", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "96", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));
        List<PolicyFieldOverride> atRenewalPolicy = List.of(new PolicyFieldOverride(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, "agr-signed-renewal-td",
                TrueUpPricingMode.CLIFF, "SIGNED-LEGACY-2023", MeasurementAggregation.PEAK, Boolean.TRUE,
                9, new BigDecimal("5"), new BigDecimal("8"), RATE_40,
                BackdatingRule.NONE, TrueDownRule.AT_RENEWAL, OverageRateMode.CONTRACTED, null, null, null));
        A4AssessmentRecord tdRes = service.assessFirstPeriod(
                TENANT, snap96, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, atRenewalPolicy, false);
        assertThat(tdRes.carryForwardShortfall()).isEqualByComparingTo("4.0000");
        assertThat(tdRes.amount()).isEqualByComparingTo("0.00");

        // Existing contract with signed FROM_WINDOW_START backdating: 3 months (103, 107, 113) -> 23 * 500 / 12 = 958.33
        Instant m1Start = Instant.parse("2026-09-01T00:00:00Z");
        Instant m2Start = Instant.parse("2026-10-01T00:00:00Z");
        Instant m3Start = Instant.parse("2026-11-01T00:00:00Z");
        Instant m3End = Instant.parse("2026-12-01T00:00:00Z");
        UUID snapBackdate = UUID.randomUUID();
        service.registerServerSnapshot(new ServerMeterSnapshot(
                snapBackdate, TENANT, CONTRACT, "SUB-T12-BD", "CORE", "cores",
                m1Start, m3End, TrueUpSnapshotStatus.FROZEN, "d".repeat(64), false,
                List.of(
                        reading(UUID.randomUUID(), "103", m1Start, m2Start, MeterReadingStatus.ATTESTED, null),
                        reading(UUID.randomUUID(), "107", m2Start, m3Start, MeterReadingStatus.ATTESTED, null),
                        reading(UUID.randomUUID(), "113", m3Start, m3End, MeterReadingStatus.ATTESTED, null))));
        List<PolicyFieldOverride> backdatePolicy = List.of(new PolicyFieldOverride(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, "agr-signed-bd",
                TrueUpPricingMode.CLIFF, "SIGNED-LEGACY-BD", MeasurementAggregation.PEAK, Boolean.TRUE,
                9, new BigDecimal("5"), new BigDecimal("8"), RATE_40,
                BackdatingRule.FROM_WINDOW_START, TrueDownRule.NEVER, OverageRateMode.CONTRACTED,
                null, null, new BigDecimal("500.00")));
        A4AssessmentRecord bdRes = service.assessFirstPeriod(
                TENANT, snapBackdate, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, backdatePolicy, false);
        assertThat(bdRes.licenceAmount()).isEqualByComparingTo("640.00");
        assertThat(bdRes.backdatingAmount()).isEqualByComparingTo("958.33");
        assertThat(bdRes.amount()).isEqualByComparingTo("1598.33");
    }

    @Test
    @DisplayName("DRG-570: disputed, incomplete, and unattested windows route to REVIEW_REQUIRED (never clean $0)")
    void drg570_disputedIncompleteAndUnattestedWindowsRouteToReviewHold() {
        CapacityTrueUpA4Service service = newService();

        // 1. Disputed window -> DISPUTED_WINDOW_HOLD, amount=null
        UUID disputedId = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                disputedId, CONTRACT, "SUB-DISP", "a", TrueUpSnapshotStatus.FROZEN, true,
                List.of(reading(UUID.randomUUID(), "105", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));
        A4AssessmentRecord dispRes = service.assessFirstPeriod(
                TENANT, disputedId, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);
        assertThat(dispRes.state()).isEqualTo(A4AssessmentState.REVIEW_REQUIRED);
        assertThat(dispRes.reviewHoldReason()).isEqualTo(ReviewHoldReason.DISPUTED_WINDOW_HOLD);
        assertThat(dispRes.amount()).isNull();
        assertThat(service.listReviewHolds(TENANT, disputedId)).hasSize(1);

        // 2. Incomplete window (starts 1 day after WIN_START) -> INCOMPLETE_WINDOW_HOLD, amount=null
        UUID incompleteId = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                incompleteId, CONTRACT, "SUB-GAP", "b", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "113",
                        Instant.parse("2026-11-02T00:00:00Z"), WIN_END, MeterReadingStatus.ATTESTED, null))));
        A4AssessmentRecord gapRes = service.assessFirstPeriod(
                TENANT, incompleteId, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);
        assertThat(gapRes.state()).isEqualTo(A4AssessmentState.REVIEW_REQUIRED);
        assertThat(gapRes.reviewHoldReason()).isEqualTo(ReviewHoldReason.INCOMPLETE_WINDOW_HOLD);
        assertThat(gapRes.amount()).isNull();

        // 3. Unattested reading (PROVISIONAL instead of ATTESTED) -> UNATTESTED_SNAPSHOT_HOLD, amount=null
        UUID unattestedId = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                unattestedId, CONTRACT, "SUB-UNATT", "c", TrueUpSnapshotStatus.FROZEN, false,
                List.of(reading(UUID.randomUUID(), "113", WIN_START, WIN_END, MeterReadingStatus.PROVISIONAL, null))));
        A4AssessmentRecord unattRes = service.assessFirstPeriod(
                TENANT, unattestedId, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);
        assertThat(unattRes.state()).isEqualTo(A4AssessmentState.REVIEW_REQUIRED);
        assertThat(unattRes.reviewHoldReason()).isEqualTo(ReviewHoldReason.UNATTESTED_SNAPSHOT_HOLD);
        assertThat(unattRes.amount()).isNull();

        UUID unfrozenId = UUID.randomUUID();
        service.registerServerSnapshot(snapshot(
                unfrozenId, CONTRACT, "SUB-OPEN", "d", TrueUpSnapshotStatus.OPEN, false,
                List.of(reading(UUID.randomUUID(), "113", WIN_START, WIN_END, MeterReadingStatus.ATTESTED, null))));
        A4AssessmentRecord openRes = service.assessFirstPeriod(
                TENANT, unfrozenId, "admin-1", ENTITLEMENT_100, "USD", ASSESS_DATE, excessOnlyTerms(), true);
        assertThat(openRes.state()).isEqualTo(A4AssessmentState.REVIEW_REQUIRED);
        assertThat(openRes.reviewHoldReason()).isEqualTo(ReviewHoldReason.UNATTESTED_SNAPSHOT_HOLD);
        assertThat(openRes.amount()).isNull();
    }

    @Test
    @DisplayName("DRG-1034: per-field 5-rung precedence (CLAUSE > LINE > AGREEMENT > ACCOUNT > DEFAULT) tracks fieldSources & validates combined policy")
    void perFieldPolicyPrecedenceAndCombinedValidation() {
        List<PolicyFieldOverride> layers = List.of(
                new PolicyFieldOverride(UUID.randomUUID(), 1, TrueUpPolicyScope.ACCOUNT, "acct-1",
                        null, null, MeasurementAggregation.AVERAGE, Boolean.TRUE,
                        12, new BigDecimal("3"), new BigDecimal("4"), new BigDecimal("50.00"),
                        null, null, null, null, null, null),
                new PolicyFieldOverride(UUID.randomUUID(), 2, TrueUpPolicyScope.AGREEMENT, "agr-7",
                        null, null, null, null,
                        null, new BigDecimal("5"), null, RATE_40,
                        null, null, null, null, null, null),
                new PolicyFieldOverride(UUID.randomUUID(), 3, TrueUpPolicyScope.LINE, "line-2",
                        null, null, MeasurementAggregation.PEAK, null,
                        null, null, null, null,
                        null, null, null, null, null, null),
                new PolicyFieldOverride(UUID.randomUUID(), 4, TrueUpPolicyScope.CLAUSE, "clause-99",
                        null, null, null, null,
                        null, null, new BigDecimal("8"), null,
                        null, null, null, null, null, null));

        ResolvedTrueUpPolicy resolved = TrueUpPolicyResolver.resolvePerField(layers, true);
        assertThat(resolved.pricingMode()).isEqualTo(TrueUpPricingMode.EXCESS_ONLY);
        assertThat(resolved.effectiveRule().packSize()).isEqualByComparingTo("8");
        assertThat(resolved.effectiveRule().aggregation()).isEqualTo(MeasurementAggregation.PEAK);
        assertThat(resolved.effectiveRule().tolerancePct()).isEqualByComparingTo("5");
        assertThat(resolved.effectiveRule().measurementWindowMonths()).isEqualTo(12);
        assertThat(resolved.effectiveRule().trueDownRule()).isEqualTo(TrueDownRule.NEVER);
        assertThat(resolved.effectiveRule().backdatingRule()).isEqualTo(BackdatingRule.NONE);

        assertThat(resolved.fieldSources())
                .containsEntry("packSize", "CLAUSE:clause-99")
                .containsEntry("aggregation", "LINE:line-2")
                .containsEntry("tolerancePct", "AGREEMENT:agr-7")
                .containsEntry("overageUnitRate", "AGREEMENT:agr-7")
                .containsEntry("measurementWindowMonths", "ACCOUNT:acct-1")
                .containsEntry("pricingMode", "DEFAULT:system-baseline");

        // Combined policy validation: new EXCESS_ONLY contract disallows backdating
        List<PolicyFieldOverride> invalidBackdateOnNew = List.of(new PolicyFieldOverride(
                UUID.randomUUID(), 1, TrueUpPolicyScope.AGREEMENT, "agr-bad",
                TrueUpPricingMode.EXCESS_ONLY, null, MeasurementAggregation.PEAK, Boolean.TRUE,
                9, new BigDecimal("5"), new BigDecimal("8"), RATE_40,
                BackdatingRule.FROM_WINDOW_START, TrueDownRule.NEVER, OverageRateMode.CONTRACTED, null, null, null));
        assertThatThrownBy(() -> TrueUpPolicyResolver.resolvePerField(invalidBackdateOnNew, true))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(TrueUpPolicyResolver.INVALID_COMBINED_TRUEUP_POLICY));
    }
}
