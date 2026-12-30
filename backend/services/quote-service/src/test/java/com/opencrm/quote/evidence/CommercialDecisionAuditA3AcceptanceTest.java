package com.opencrm.quote.evidence;

import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CapabilityEvidenceBinding;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialAuditStatus;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialDecisionAuditRecord;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ExactReuseKey;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ImmutableAuditTraceView;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MediaEvidenceRef;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MissingEvidenceLink;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MissingLinkType;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.PricingRuleOutcomeLineage;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RecordCommercialDecisionCommand;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RevisionReplayView;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.StoredEvidenceReplayView;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-612 (Decision A3.1..A3.4) acceptance tests covering strict 10-field reuse isolation,
 * out-of-order revision v8/v7 supersession idempotency, offline immutable-ID trace with explicit
 * missing-link reporting, release-identity drift quarantine, and stored capability/media replay.
 */
@Tag("unit")
@DisplayName("DRG-612 (Decision A3.1..A3.4) commercial-decision audit for pricing-rule outcomes")
class CommercialDecisionAuditA3AcceptanceTest {

    private static final String TENANT_1 = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_2 = "22222222-2222-4222-8222-222222222222";
    private static final Instant EFF_TIME = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-13T07:20:00Z");
    private static final String SHARED_FEATURE_HASH = "f".repeat(64);
    private static final String RUBRIC_DIGEST_V1 = "1".repeat(64);
    private static final String RUBRIC_DIGEST_V2 = "2".repeat(64);

    private CommercialDecisionAuditService newService() {
        @SuppressWarnings("unchecked")
        ObjectProvider<CommercialDecisionAuditRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return new CommercialDecisionAuditService(provider, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    private PricingRuleOutcomeLineage fullPricingLineage(String calcId) {
        return new PricingRuleOutcomeLineage(
                calcId, "POL-TRUEUP-1", "v3", "EXCESS_ONLY",
                List.of("RULE-VOLUME-TIER-2", "RULE-MARGIN-FLOOR-CHECK"),
                "c".repeat(64), "d".repeat(64));
    }

    private CapabilityEvidenceBinding approvedJevCapability(String observedRelease, boolean observed) {
        return new CapabilityEvidenceBinding(
                "cap-v2", "REST_TLS", "ENTERPRISE",
                "typesafe/jev", "typesafe/jev",
                "jev-1.13", observedRelease, observed,
                "e".repeat(64),
                List.of(new MediaEvidenceRef("a".repeat(64), "pdf-text-v3", "pages:1-4")));
    }

    private RecordCommercialDecisionCommand command(
            String subjectId,
            int rev,
            String rubricVersion,
            String rubricDigest,
            String evalId,
            String advisoryEvalId,
            PricingRuleOutcomeLineage pricingLineage,
            String governanceVerdictId,
            String authId,
            String appliedLineId,
            CapabilityEvidenceBinding cap) {
        return new RecordCommercialDecisionCommand(
                "scope-emea", "QUOTE", subjectId, rev, "RENEW", EFF_TIME,
                "trace-" + subjectId + "-v" + rev,
                SHARED_FEATURE_HASH, rubricVersion, rubricDigest,
                "jev-eval-1", "cal-v1", evalId, advisoryEvalId,
                pricingLineage, governanceVerdictId, authId, appliedLineId, cap);
    }

    @Test
    @DisplayName("A3.1: identical feature bands across Q1/Q2, changed rubric version, and T1/T2 yield ZERO cross-subject, cross-version, or cross-tenant reuse")
    void a3_1_strictRevisionSubjectRubricAndTenantIsolation() {
        CommercialDecisionAuditService service = newService();

        CommercialDecisionAuditRecord q1Rec = service.recordDecision(TENANT_1, "desk-1", command(
                "Q1", 1, "rubric-v1", RUBRIC_DIGEST_V1, "eval-q1-1", "adv-q1",
                fullPricingLineage("calc-q1"), "verdict-q1", "auth-q1", "line-q1-1",
                approvedJevCapability("jev-1.13", true)));

        CommercialDecisionAuditRecord q2Rec = service.recordDecision(TENANT_1, "desk-1", command(
                "Q2", 1, "rubric-v2", RUBRIC_DIGEST_V2, "eval-q2-1", "adv-q2",
                fullPricingLineage("calc-q2"), "verdict-q2", "auth-q2", "line-q2-1",
                approvedJevCapability("jev-1.13", true)));

        // Exact 10-field match for Q1 succeeds and returns ONLY Q1
        ExactReuseKey q1Key = new ExactReuseKey(TENANT_1, "scope-emea", "Q1", 1, "RENEW",
                EFF_TIME, SHARED_FEATURE_HASH, RUBRIC_DIGEST_V1, "jev-eval-1", "cal-v1");
        assertThat(service.findReusableAudit(q1Key)).contains(q1Rec);

        // Cross-rubric-version lookup on Q1 (using Q2's rubricDigest) -> EMPTY (no cross-version reuse!)
        ExactReuseKey q1WrongRubric = new ExactReuseKey(TENANT_1, "scope-emea", "Q1", 1, "RENEW",
                EFF_TIME, SHARED_FEATURE_HASH, RUBRIC_DIGEST_V2, "jev-eval-1", "cal-v1");
        assertThat(service.findReusableAudit(q1WrongRubric)).isEmpty();

        // Cross-subject lookup (Q2 with Q1's rubricDigest & identical featureHash) -> EMPTY (no cross-subject reuse!)
        ExactReuseKey q2WithQ1Rubric = new ExactReuseKey(TENANT_1, "scope-emea", "Q2", 1, "RENEW",
                EFF_TIME, SHARED_FEATURE_HASH, RUBRIC_DIGEST_V1, "jev-eval-1", "cal-v1");
        assertThat(service.findReusableAudit(q2WithQ1Rubric)).isEmpty();

        // Cross-tenant lookup (T2 with identical Q1 featureHash/subjectId/rubric) -> EMPTY (no cross-tenant reuse!)
        ExactReuseKey tenant2Key = new ExactReuseKey(TENANT_2, "scope-emea", "Q1", 1, "RENEW",
                EFF_TIME, SHARED_FEATURE_HASH, RUBRIC_DIGEST_V1, "jev-eval-1", "cal-v1");
        assertThat(service.findReusableAudit(tenant2Key)).isEmpty();

        // Exact Q2 match returns ONLY Q2
        ExactReuseKey q2Key = new ExactReuseKey(TENANT_1, "scope-emea", "Q2", 1, "RENEW",
                EFF_TIME, SHARED_FEATURE_HASH, RUBRIC_DIGEST_V2, "jev-eval-1", "cal-v1");
        assertThat(service.findReusableAudit(q2Key)).contains(q2Rec);
    }

    @Test
    @DisplayName("A3.2: v8 arrives before stale v7 (delivered twice) -> v8 remains ACTIVE, v7 is SUPERSEDED with at most 1 logical row and 0 subject mutations")
    void a3_2_outOfOrderV8BeforeDuplicateStaleV7SupersessionIdempotency() {
        CommercialDecisionAuditService service = newService();

        // Revision v8 arrives first
        CommercialDecisionAuditRecord v8 = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-ORD", 8, "rubric-v2", RUBRIC_DIGEST_V2, "eval-v8", "adv-v8",
                fullPricingLineage("calc-v8"), "verdict-v8", "auth-v8", "line-v8",
                approvedJevCapability("jev-1.13", true)));
        assertThat(v8.status()).isEqualTo(CommercialAuditStatus.ACTIVE);
        assertThat(v8.businessSubjectMutated()).isFalse();

        // Stale v7 arrives late (1st delivery) -> recorded as SUPERSEDED
        CommercialDecisionAuditRecord v7First = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-ORD", 7, "rubric-v1", RUBRIC_DIGEST_V1, "eval-v7", "adv-v7",
                fullPricingLineage("calc-v7"), "verdict-v7", "auth-v7", "line-v7",
                approvedJevCapability("jev-1.13", true)));
        assertThat(v7First.status()).isEqualTo(CommercialAuditStatus.SUPERSEDED);
        assertThat(v7First.idempotentDuplicate()).isFalse();
        assertThat(v7First.businessSubjectMutated()).isFalse();

        // Stale v7 arrives AGAIN (duplicate 2nd delivery) -> idempotent dedupe, NO second row created!
        CommercialDecisionAuditRecord v7Second = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-ORD", 7, "rubric-v1", RUBRIC_DIGEST_V1, "eval-v7", "adv-v7",
                fullPricingLineage("calc-v7"), "verdict-v7", "auth-v7", "line-v7",
                approvedJevCapability("jev-1.13", true)));
        assertThat(v7Second.id()).isEqualTo(v7First.id());
        assertThat(v7Second.status()).isEqualTo(CommercialAuditStatus.SUPERSEDED);
        assertThat(v7Second.idempotentDuplicate()).isTrue();
        assertThat(v7Second.businessSubjectMutated()).isFalse();

        // v8 remains active visible record; exactly 2 total logical rows (1 for v8, 1 for v7)
        assertThat(service.resolveActiveRecord(TENANT_1, "Q-ORD")).contains(v8);
        assertThat(service.listBySubject(TENANT_1, "Q-ORD")).hasSize(2);
    }

    @Test
    @DisplayName("A3.3: offline immutable-ID trace joins pricing rule outcome, verdict, approval & applied line with 0 model calls and reports missing links explicitly without fabricating verdicts")
    void a3_3_offlineImmutableIdTraceSurfacesMissingLinksWithoutFabricatingVerdicts() {
        CommercialDecisionAuditService service = newService();

        // Complete applied line trace
        CommercialDecisionAuditRecord completeRec = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-TRACE-FULL", 3, "rubric-v2", RUBRIC_DIGEST_V2, "eval-full", "adv-full",
                fullPricingLineage("calc-full"), "verdict-full", "auth-full", "applied-line-3",
                approvedJevCapability("jev-1.13", true)));

        ImmutableAuditTraceView fullTrace = service.traceByImmutableIds(TENANT_1, "Q-TRACE-FULL", 3);
        assertThat(fullTrace.offlineModelCallsMade()).isFalse();
        assertThat(fullTrace.verdictFabricated()).isFalse();
        assertThat(fullTrace.complete()).isTrue();
        assertThat(fullTrace.missingLinks()).isEmpty();
        assertThat(fullTrace.activeRecord().pricingLineage().pricingCalculationId()).isEqualTo("calc-full");
        assertThat(fullTrace.activeRecord().pricingLineage().rulesFired())
                .containsExactly("RULE-VOLUME-TIER-2", "RULE-MARGIN-FLOOR-CHECK");
        assertThat(fullTrace.activeRecord().appliedLineId()).isEqualTo("applied-line-3");

        // Stored capability & media evidence replay without resending raw evidence
        StoredEvidenceReplayView replay = service.replayStoredEvidence(TENANT_1, completeRec.id());
        assertThat(replay.resentRawEvidence()).isFalse();
        assertThat(replay.canonicalEvidenceDigest()).isEqualTo("e".repeat(64));
        assertThat(replay.mediaEvidence()).hasSize(1);
        assertThat(replay.mediaEvidence().get(0).transformationVersion()).isEqualTo("pdf-text-v3");
        assertThat(replay.mediaEvidence().get(0).authorizedRange()).isEqualTo("pages:1-4");

        // Missing advisory model (offline) & missing governance verdict -> reported explicitly, NEVER fabricated!
        service.recordDecision(TENANT_1, "desk-1", command(
                "Q-TRACE-GAP", 2, "rubric-v2", RUBRIC_DIGEST_V2, "eval-gap", null,
                fullPricingLineage("calc-gap"), null, "auth-gap", "applied-line-2",
                approvedJevCapability("jev-1.13", true)));

        ImmutableAuditTraceView gapTrace = service.traceByImmutableIds(TENANT_1, "Q-TRACE-GAP", 2);
        assertThat(gapTrace.offlineModelCallsMade()).isFalse();
        assertThat(gapTrace.verdictFabricated()).isFalse();
        assertThat(gapTrace.complete()).isFalse();
        assertThat(gapTrace.missingLinks())
                .extracting(MissingEvidenceLink::linkType)
                .containsExactlyInAnyOrder(MissingLinkType.GOVERNANCE_VERDICT, MissingLinkType.ADVISORY_EVALUATION);
    }

    @Test
    @DisplayName("A3.4: release-identity drift (approved jev-1.13 vs observed jev-1.14-unapproved) quarantines record, retains observed identity, invalidates reuse, and never labels absent release as observed")
    void a3_4_releaseIdentityDriftQuarantineAndUnobservedReleaseTruth() {
        CommercialDecisionAuditService service = newService();

        // Case 1: Observed returned release differs from approved jev-1.13 -> QUARANTINED_RELEASE_DRIFT
        CommercialDecisionAuditRecord drifted = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-DRIFT", 1, "rubric-v2", RUBRIC_DIGEST_V2, "eval-drift", "adv-drift",
                fullPricingLineage("calc-drift"), "verdict-drift", "auth-drift", "line-drift",
                approvedJevCapability("jev-1.14-unapproved", true)));

        assertThat(drifted.status()).isEqualTo(CommercialAuditStatus.QUARANTINED_RELEASE_DRIFT);
        assertThat(drifted.requalificationRequired()).isTrue();
        assertThat(drifted.cacheReusable()).isFalse();
        assertThat(drifted.capabilityBinding().requestedModelId()).isEqualTo("typesafe/jev");
        assertThat(drifted.capabilityBinding().approvedReleaseId()).isEqualTo("jev-1.13");
        assertThat(drifted.capabilityBinding().observedReleaseId()).isEqualTo("jev-1.14-unapproved");
        assertThat(drifted.capabilityBinding().releaseIdentityObserved()).isTrue();
        assertThat(drifted.quarantineReason()).contains(CommercialDecisionAuditService.RELEASE_DRIFT_DETECTED);

        // Quarantined record is NEVER returned for reuse!
        ExactReuseKey driftKey = new ExactReuseKey(TENANT_1, "scope-emea", "Q-DRIFT", 1, "RENEW",
                EFF_TIME, SHARED_FEATURE_HASH, RUBRIC_DIGEST_V2, "jev-eval-1", "cal-v1");
        assertThat(service.findReusableAudit(driftKey)).isEmpty();

        // Case 2: Absent observed release even if caller falsely passes releaseIdentityObserved=true -> coerced to false & quarantined!
        CommercialDecisionAuditRecord unobserved = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-UNOBS", 1, "rubric-v2", RUBRIC_DIGEST_V2, "eval-unobs", "adv-unobs",
                fullPricingLineage("calc-unobs"), "verdict-unobs", "auth-unobs", "line-unobs",
                approvedJevCapability(null, true)));

        assertThat(unobserved.status()).isEqualTo(CommercialAuditStatus.QUARANTINED_RELEASE_DRIFT);
        assertThat(unobserved.requalificationRequired()).isTrue();
        assertThat(unobserved.capabilityBinding().observedReleaseId()).isNull();
        assertThat(unobserved.capabilityBinding().releaseIdentityObserved()).isFalse();
        assertThat(unobserved.quarantineReason()).contains(CommercialDecisionAuditService.RELEASE_IDENTITY_NOT_OBSERVED);

        // Case 3: Omitting approvedReleaseId must not mark the record ACTIVE or reusable
        CapabilityEvidenceBinding noApproved = new CapabilityEvidenceBinding(
                "cap-v2", "REST_TLS", "ENTERPRISE",
                "typesafe/jev", "typesafe/jev",
                null, "jev-1.13", true,
                "e".repeat(64),
                List.of());
        CommercialDecisionAuditRecord unbound = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-NOAPPROVED", 1, "rubric-v2", RUBRIC_DIGEST_V2, "eval-noapproved", "adv-noapproved",
                fullPricingLineage("calc-noapproved"), "verdict-noapproved", "auth-noapproved", "line-noapproved",
                noApproved));
        assertThat(unbound.status()).isEqualTo(CommercialAuditStatus.QUARANTINED_RELEASE_DRIFT);
        assertThat(unbound.cacheReusable()).isFalse();
    }

    @Test
    @DisplayName("tenant isolation: tenant 2 cannot trace or replay tenant 1 decisions even with the same subject id")
    void tenantIsolationOnTraceAndReplay() {
        CommercialDecisionAuditService service = newService();
        CommercialDecisionAuditRecord rec = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-ISO", 1, "rubric-v1", RUBRIC_DIGEST_V1, "eval-iso", "adv-iso",
                fullPricingLineage("calc-iso"), "verdict-iso", "auth-iso", "line-iso",
                approvedJevCapability("jev-1.13", true)));

        assertThatThrownBy(() -> service.traceByImmutableIds(TENANT_2, "Q-ISO", 1))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.replayStoredEvidence(TENANT_2, rec.id()))
                .isInstanceOf(ResourceNotFoundException.class);

        RevisionReplayView crossTenantReplay = service.replayRevision(TENANT_2, "Q-ISO", 1);
        assertThat(crossTenantReplay.records()).isEmpty();
        assertThat(crossTenantReplay.complete()).isFalse();
        assertThat(crossTenantReplay.missingLinks()).isNotEmpty();
        assertThat(crossTenantReplay.missingLinks())
                .extracting(MissingEvidenceLink::linkType)
                .contains(MissingLinkType.COMMERCIAL_DECISION);
        assertThat(service.listBySubject(TENANT_2, "Q-ISO")).isEmpty();
        assertThat(service.traceByImmutableIds(TENANT_1, "Q-ISO", 1).records()).containsExactly(rec);
    }

    @Test
    @DisplayName("historical replay: an older revision's decisions replay exactly after a later revision is recorded")
    void historicalReplayReturnsOlderRevisionExactly() {
        CommercialDecisionAuditService service = newService();
        CommercialDecisionAuditRecord v7 = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-REPLAY", 7, "rubric-v1", RUBRIC_DIGEST_V1, "eval-v7", "adv-v7",
                fullPricingLineage("calc-v7"), "verdict-v7", "auth-v7", "line-v7",
                approvedJevCapability("jev-1.13", true)));
        service.recordDecision(TENANT_1, "desk-1", command(
                "Q-REPLAY", 8, "rubric-v2", RUBRIC_DIGEST_V2, "eval-v8", "adv-v8",
                fullPricingLineage("calc-v8"), "verdict-v8", "auth-v8", "line-v8",
                approvedJevCapability("jev-1.13", true)));

        RevisionReplayView replayV7 = service.replayRevision(TENANT_1, "Q-REPLAY", 7);
        assertThat(replayV7.evaluatorInvoked()).isFalse();
        assertThat(replayV7.verdictFabricated()).isFalse();
        assertThat(replayV7.resentRawEvidence()).isFalse();
        assertThat(replayV7.complete()).isTrue();
        assertThat(replayV7.missingLinks()).isEmpty();
        assertThat(replayV7.records()).hasSize(1);
        CommercialDecisionAuditRecord replayed = replayV7.records().get(0);
        assertThat(replayed.id()).isEqualTo(v7.id());
        assertThat(replayed.businessRevision()).isEqualTo(7);
        assertThat(replayed.pricingLineage().pricingCalculationId()).isEqualTo("calc-v7");
        assertThat(replayed.governanceVerdictId()).isEqualTo("verdict-v7");
        assertThat(replayed.authorizationId()).isEqualTo("auth-v7");
        assertThat(replayed.appliedLineId()).isEqualTo("line-v7");
        assertThat(replayed.advisoryEvaluationId()).isEqualTo("adv-v7");

        ImmutableAuditTraceView traceV7 = service.traceByImmutableIds(TENANT_1, "Q-REPLAY", 7);
        assertThat(traceV7.records()).extracting(CommercialDecisionAuditRecord::id).containsExactly(v7.id());
        assertThat(traceV7.activeRecord().businessRevision()).isEqualTo(8);
    }

    @Test
    @DisplayName("missing evidence is never silently empty: absent revision and later incomplete evaluation are reported")
    void missingEvidenceNeverSilentlyEmpty() {
        CommercialDecisionAuditService service = newService();

        RevisionReplayView absent = service.replayRevision(TENANT_1, "Q-ABSENT", 3);
        assertThat(absent.records()).isEmpty();
        assertThat(absent.complete()).isFalse();
        assertThat(absent.missingLinks()).isNotEmpty();
        assertThat(absent.verdictFabricated()).isFalse();

        service.recordDecision(TENANT_1, "desk-1", command(
                "Q-MULTI", 2, "rubric-v2", RUBRIC_DIGEST_V2, "eval-complete", "adv-complete",
                fullPricingLineage("calc-complete"), "verdict-complete", "auth-complete", "line-complete",
                approvedJevCapability("jev-1.13", true)));
        service.recordDecision(TENANT_1, "desk-1", command(
                "Q-MULTI", 2, "rubric-v2", RUBRIC_DIGEST_V2, "eval-gap", "adv-gap",
                fullPricingLineage("calc-gap"), "verdict-gap", null, "line-gap",
                approvedJevCapability("jev-1.13", true)));

        ImmutableAuditTraceView multi = service.traceByImmutableIds(TENANT_1, "Q-MULTI", 2);
        assertThat(multi.records()).hasSize(2);
        assertThat(multi.complete()).isFalse();
        assertThat(multi.missingLinks()).isNotEmpty();
        assertThat(multi.missingLinks())
                .extracting(MissingEvidenceLink::linkType)
                .contains(MissingLinkType.AUTHORIZATION);
        assertThat(multi.verdictFabricated()).isFalse();
    }

    @Test
    @DisplayName("reuse is refused when a higher revision exists even if that later revision is quarantined")
    void reuseRefusedWhenHigherQuarantinedRevisionExists() {
        CommercialDecisionAuditService service = newService();
        service.recordDecision(TENANT_1, "desk-1", command(
                "Q-REUSE", 1, "rubric-v1", RUBRIC_DIGEST_V1, "eval-r1", "adv-r1",
                fullPricingLineage("calc-r1"), "verdict-r1", "auth-r1", "line-r1",
                approvedJevCapability("jev-1.13", true)));
        service.recordDecision(TENANT_1, "desk-1", command(
                "Q-REUSE", 2, "rubric-v1", RUBRIC_DIGEST_V1, "eval-r2", "adv-r2",
                fullPricingLineage("calc-r2"), "verdict-r2", "auth-r2", "line-r2",
                approvedJevCapability("jev-1.14-unapproved", true)));

        ExactReuseKey v1Key = new ExactReuseKey(TENANT_1, "scope-emea", "Q-REUSE", 1, "RENEW",
                EFF_TIME, SHARED_FEATURE_HASH, RUBRIC_DIGEST_V1, "jev-eval-1", "cal-v1");
        assertThat(service.findReusableAudit(v1Key)).isEmpty();
    }
}
