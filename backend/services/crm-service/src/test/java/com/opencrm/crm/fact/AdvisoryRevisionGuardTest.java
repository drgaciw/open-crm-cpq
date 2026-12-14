package com.opencrm.crm.fact;

import com.opencrm.crm.fact.AdvisoryRevisionGuard.AdvisoryEvaluationCommand;
import com.opencrm.crm.fact.AdvisoryRevisionGuard.AdvisoryEvaluationRecord;
import com.opencrm.crm.fact.AdvisoryRevisionGuard.RevisionDisposition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
@DisplayName("A3.2: AdvisoryRevisionGuard out-of-order Lead v8/v7 ordering and duplicate replay idempotency")
class AdvisoryRevisionGuardTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-12T18:00:00Z"), ZoneOffset.UTC);

    private AdvisoryRevisionGuard guard;

    @BeforeEach
    void setUp() {
        guard = new AdvisoryRevisionGuard(FIXED_CLOCK);
    }

    @Test
    @DisplayName("A3.2: Lead v8 arrives before v7, then stale v7 arrives twice -> v8 stays CURRENT/visible, v7 SUPERSEDED, 1 logical v7 record, 0 lead edits")
    void leadV8BeforeStaleV7AndDuplicateV7ReplayKeepsV8VisibleAndRecordsSingleSupersededV7() {
        // 1. Lead v8 arrives first -> CURRENT and visible
        AdvisoryEvaluationRecord v8 = guard.recordEvaluation(new AdvisoryEvaluationCommand(
                TENANT_A, "LEAD", 500L, 8L, "eval-v8", "lead-v8-readiness"));
        assertThat(v8.disposition()).isEqualTo(RevisionDisposition.CURRENT);
        assertThat(v8.duplicateReplay()).isFalse();
        assertThat(v8.subjectMutated()).isFalse();

        // 2. Late stale Lead v7 arrives -> recorded as SUPERSEDED without overwriting v8
        AdvisoryEvaluationRecord v7First = guard.recordEvaluation(new AdvisoryEvaluationCommand(
                TENANT_A, "LEAD", 500L, 7L, "eval-v7", "lead-v7-stale"));
        assertThat(v7First.disposition()).isEqualTo(RevisionDisposition.SUPERSEDED);
        assertThat(v7First.duplicateReplay()).isFalse();
        assertThat(v7First.subjectMutated()).isFalse();

        // 3. Stale Lead v7 arrives a second time (duplicate replay) -> idempotent hit, AT MOST 1 logical v7 record
        AdvisoryEvaluationRecord v7Replay = guard.recordEvaluation(new AdvisoryEvaluationCommand(
                TENANT_A, "LEAD", 500L, 7L, "eval-v7", "lead-v7-stale"));
        assertThat(v7Replay.disposition()).isEqualTo(RevisionDisposition.SUPERSEDED);
        assertThat(v7Replay.duplicateReplay()).isTrue();
        assertThat(v7Replay.subjectMutated()).isFalse();

        // v8 remains CURRENT & visible; exactly 1 logical record for v8 and 1 logical record for v7; 0 lead mutations
        assertThat(guard.currentVisible(TENANT_A, "LEAD", 500L)).get()
                .extracting(advisoryEvaluationRecord -> advisoryEvaluationRecord.subjectVersion(), advisoryEvaluationRecord -> advisoryEvaluationRecord.evaluationId(),
                        advisoryEvaluationRecord -> advisoryEvaluationRecord.disposition())
                .containsExactly(8L, "eval-v8", RevisionDisposition.CURRENT);
        assertThat(guard.logicalRecordCount(TENANT_A, "LEAD", 500L, 7L)).isEqualTo(1L);
        assertThat(guard.logicalRecordCount(TENANT_A, "LEAD", 500L, 8L)).isEqualTo(1L);
        assertThat(guard.history(TENANT_A, "LEAD", 500L)).hasSize(2);
        assertThat(guard.history(TENANT_A, "LEAD", 500L))
                .allSatisfy(rec -> assertThat(rec.subjectMutated()).isFalse());
    }

    @Test
    @DisplayName("A3.2: newer revision v9 supersedes prior CURRENT v8 cleanly and stays isolated per tenant")
    void newerRevisionSupersedesOlderCurrentAndRespectsTenantIsolation() {
        guard.recordEvaluation(new AdvisoryEvaluationCommand(TENANT_A, "LEAD", 500L, 8L, "eval-v8", "v8"));
        AdvisoryEvaluationRecord v9 = guard.recordEvaluation(
                new AdvisoryEvaluationCommand(TENANT_A, "LEAD", 500L, 9L, "eval-v9", "v9"));

        assertThat(v9.disposition()).isEqualTo(RevisionDisposition.CURRENT);
        assertThat(guard.currentVisible(TENANT_A, "LEAD", 500L)).get()
                .extracting(advisoryEvaluationRecord -> advisoryEvaluationRecord.subjectVersion()).isEqualTo(9L);
        assertThat(guard.history(TENANT_A, "LEAD", 500L))
                .filteredOn(r -> r.subjectVersion() == 8L)
                .singleElement()
                .extracting(advisoryEvaluationRecord -> advisoryEvaluationRecord.disposition())
                .isEqualTo(RevisionDisposition.SUPERSEDED);

        // Tenant B is completely isolated from Tenant A's high-water mark
        AdvisoryEvaluationRecord tenantBv7 = guard.recordEvaluation(
                new AdvisoryEvaluationCommand(TENANT_B, "LEAD", 500L, 7L, "eval-b-v7", "b-v7"));
        assertThat(tenantBv7.disposition()).isEqualTo(RevisionDisposition.CURRENT);
        assertThat(guard.currentVisible(TENANT_B, "LEAD", 500L)).get()
                .extracting(advisoryEvaluationRecord -> advisoryEvaluationRecord.subjectVersion()).isEqualTo(7L);
    }
}
