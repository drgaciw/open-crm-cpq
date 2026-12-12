package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationResult;
import com.opencrm.ai.decision.DecisionModels.EvaluationRunAuditRow;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RawEvaluationPayload;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("A3.4 Release-Identity Drift Quarantine in DecisionEvaluationService")
class DecisionReleaseDriftQuarantineTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T15:00:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("A3.4: Selector stays typesafe/jev while observedReleaseId differs from approvedReleaseId -> quarantined, audited, cache invalidated, requalification required")
    void quarantinesOnReleaseIdentityMismatchInvalidatesCacheAndRetainsAuditIdentity() {
        DecisionRubricRepository repo = mock(DecisionRubricRepository.class);
        RubricVersionRecord rubric = rubricWithApprovedRelease("typesafe/jev", "jev-release-2026.11");
        when(repo.findById(TENANT_A, rubric.id())).thenReturn(Optional.of(rubric));

        AtomicReference<String> observedRelease = new AtomicReference<>("jev-release-2026.11");
        DecisionEvaluatorAdapter adapter = new DecisionEvaluatorAdapter() {
            @Override
            public ProviderKind provider() {
                return ProviderKind.JEV;
            }

            @Override
            public RawEvaluationPayload evaluate(RubricVersionRecord r, DecisionEvaluationRequest req) {
                return new RawEvaluationPayload(
                        ProviderKind.JEV,
                        "typesafe/jev",
                        "resp-rel-1",
                        new BigDecimal("0.000017892"),
                        List.of(),
                        List.of(),
                        List.of(new ScoreResponse(
                                "c1", List.of("L0", "L1", "L2"),
                                List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100.00"), null, "typesafe/jev", "resp-rel-1",
                                new BigDecimal("0.000017892"))),
                        observedRelease.get(),
                        true);
            }
        };

        DecisionEvaluationService service = new DecisionEvaluationService(
                repo, new DecisionScoringEngine(), List.of(adapter), CLOCK);

        // 1. Matching approved release -> EVALUATED, not quarantined, cacheable
        DecisionEvaluationResult baseline = service.evaluate(TENANT_A, new DecisionEvaluationRequest(
                rubric.id(), "deal-42", "corr-base", List.of(), List.of()));
        assertThat(baseline.status()).isEqualTo(EvaluationStatus.EVALUATED);
        assertThat(baseline.releaseQuarantined()).isFalse();
        assertThat(baseline.requalificationRequired()).isFalse();
        assertThat(baseline.cacheReusable()).isTrue();
        assertThat(baseline.requestedModelId()).isEqualTo("typesafe/jev");
        assertThat(baseline.returnedModelId()).isEqualTo("typesafe/jev");
        assertThat(baseline.approvedReleaseId()).isEqualTo("jev-release-2026.11");
        assertThat(baseline.observedReleaseId()).isEqualTo("jev-release-2026.11");
        assertThat(service.getCachedReusableResult(TENANT_A, rubric.id(), "deal-42")).isPresent();

        // 2. Selector STILL says "typesafe/jev", but observedReleaseId silently drifted to "jev-release-2026.12"
        observedRelease.set("jev-release-2026.12");
        DecisionEvaluationResult drifted = service.evaluate(TENANT_A, new DecisionEvaluationRequest(
                rubric.id(), "deal-42", "corr-drift", List.of(), List.of()));

        assertThat(drifted.status()).isEqualTo(EvaluationStatus.INVALID);
        assertThat(drifted.releaseQuarantined()).isTrue();
        assertThat(drifted.quarantineReason()).isEqualTo(DecisionEvaluationService.RELEASE_IDENTITY_MISMATCH);
        assertThat(drifted.reasonCode()).isEqualTo(DecisionEvaluationService.RELEASE_IDENTITY_MISMATCH);
        assertThat(drifted.requalificationRequired()).isTrue();
        assertThat(drifted.cacheReusable()).isFalse();
        assertThat(drifted.requestedModelId()).isEqualTo("typesafe/jev");
        assertThat(drifted.returnedModelId()).isEqualTo("typesafe/jev");
        assertThat(drifted.approvedReleaseId()).isEqualTo("jev-release-2026.11");
        assertThat(drifted.observedReleaseId()).isEqualTo("jev-release-2026.12");

        // Cache reuse MUST be invalidated after drift quarantine
        assertThat(service.getCachedReusableResult(TENANT_A, rubric.id(), "deal-42")).isEmpty();

        // Audit row retains full identity & quarantine metadata
        ArgumentCaptor<EvaluationRunAuditRow> auditCaptor = ArgumentCaptor.forClass(EvaluationRunAuditRow.class);
        verify(repo, atLeastOnce()).appendEvaluationRun(auditCaptor.capture());
        EvaluationRunAuditRow lastAudit = auditCaptor.getAllValues().getLast();
        assertThat(lastAudit.requestedModelId()).isEqualTo("typesafe/jev");
        assertThat(lastAudit.returnedModelId()).isEqualTo("typesafe/jev");
        assertThat(lastAudit.approvedReleaseId()).isEqualTo("jev-release-2026.11");
        assertThat(lastAudit.observedReleaseId()).isEqualTo("jev-release-2026.12");
        assertThat(lastAudit.releaseQuarantined()).isTrue();
        assertThat(lastAudit.quarantineReason()).isEqualTo(DecisionEvaluationService.RELEASE_IDENTITY_MISMATCH);
    }

    @Test
    @DisplayName("A3.4: Inferred release (releaseObservedDirectly=false) is NEVER labeled as observedReleaseId; cross-tenant evaluation returns 404")
    void neverLabelsInferredReleaseAsObservedAndEnforcesTenantIsolation() {
        DecisionRubricRepository repo = mock(DecisionRubricRepository.class);
        RubricVersionRecord rubric = rubricWithApprovedRelease("typesafe/jev", "jev-release-2026.11");
        when(repo.findById(TENANT_A, rubric.id())).thenReturn(Optional.of(rubric));
        when(repo.findById(TENANT_B, rubric.id())).thenReturn(Optional.empty());

        DecisionEvaluatorAdapter inferredAdapter = new DecisionEvaluatorAdapter() {
            @Override
            public ProviderKind provider() {
                return ProviderKind.JEV;
            }

            @Override
            public RawEvaluationPayload evaluate(RubricVersionRecord r, DecisionEvaluationRequest req) {
                return new RawEvaluationPayload(
                        ProviderKind.JEV,
                        "typesafe/jev",
                        "resp-inf-1",
                        new BigDecimal("0.000017892"),
                        List.of(),
                        List.of(),
                        List.of(new ScoreResponse(
                                "c1", List.of("L0", "L1", "L2"),
                                List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100.00"), null, "typesafe/jev", "resp-inf-1",
                                new BigDecimal("0.000017892"))),
                        "inferred-jev-release-guess",
                        false); // NOT directly observed!
            }
        };

        DecisionEvaluationService service = new DecisionEvaluationService(
                repo, new DecisionScoringEngine(), List.of(inferredAdapter), CLOCK);

        DecisionEvaluationResult result = service.evaluate(TENANT_A, new DecisionEvaluationRequest(
                rubric.id(), "deal-99", "corr-inf", List.of(), List.of()));
        assertThat(result.status()).isEqualTo(EvaluationStatus.EVALUATED);
        assertThat(result.observedReleaseId()).isNull();
        assertThat(result.approvedReleaseId()).isEqualTo("jev-release-2026.11");
        assertThat(result.releaseQuarantined()).isFalse();

        // Cross-tenant evaluation fails closed with 404 ResourceNotFoundException
        assertThatThrownBy(() -> service.evaluate(TENANT_B, new DecisionEvaluationRequest(
                rubric.id(), "deal-99", "corr-foreign", List.of(), List.of())))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static RubricVersionRecord rubricWithApprovedRelease(String selector, String approvedReleaseId) {
        return new RubricVersionRecord(
                UUID.randomUUID(), TENANT_A, "deal-priority", 1, RubricStatus.ACTIVE,
                "author-1", "approver-2", "a".repeat(64),
                new RubricDefinition("deal-priority", "Deal Priority",
                        List.of(new RubricQuestion("c1", QuestionKind.SCORE, "Score", BigDecimal.ONE, true,
                                List.of(new RubricLevel("L0", "Low"), new RubricLevel("L1", "Med"), new RubricLevel("L2", "High")),
                                null, List.of())),
                        List.of(), Set.of()),
                new CapabilityProfile(
                        Set.of(ProviderKind.JEV),
                        Map.of(ProviderKind.JEV, selector),
                        10, 4000,
                        Map.of(ProviderKind.JEV, approvedReleaseId)),
                null, CLOCK.instant(), CLOCK.instant(), CLOCK.instant(), null);
    }
}
