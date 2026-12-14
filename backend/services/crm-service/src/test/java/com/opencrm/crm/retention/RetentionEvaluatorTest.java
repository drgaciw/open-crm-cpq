package com.opencrm.crm.retention;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** ApplyRetentionPolicy is evaluation only: it reports what a purge would remove and never removes anything. */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
class RetentionEvaluatorTest {

    private static final String TENANT = "tenant-a";
    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    private static final String OLD = "00000000-0000-4000-8000-000000000001";
    private static final String HELD = "00000000-0000-4000-8000-000000000002";
    private static final String RECENT = "00000000-0000-4000-8000-000000000003";
    private static final String ACTIVE = "00000000-0000-4000-8000-000000000004";

    @Mock
    private RetentionPolicyService policies;
    @Mock
    private LegalHoldService holds;

    @Test
    void heldRecordsAreExcludedEvenWhenPastRetention() {
        Map<RetentionRecordType, Integer> days = new EnumMap<>(RetentionRecordType.class);
        days.put(RetentionRecordType.CONTACT, 30);
        when(policies.effectiveDays(TENANT)).thenReturn(days);
        when(holds.heldRecordIds(eq(TENANT), eq(RetentionRecordType.CONTACT), anyCollection()))
                .thenReturn(Set.of(HELD));

        RetentionEvaluator evaluator = new RetentionEvaluator(policies, holds);
        List<RetentionDecision> decisions = evaluator.evaluate(TENANT, List.of(
                new RetentionCandidate(RetentionRecordType.CONTACT, OLD, NOW.minus(Duration.ofDays(31))),
                new RetentionCandidate(RetentionRecordType.CONTACT, HELD, NOW.minus(Duration.ofDays(400))),
                new RetentionCandidate(RetentionRecordType.CONTACT, RECENT, NOW.minus(Duration.ofDays(29))),
                new RetentionCandidate(RetentionRecordType.CONTACT, ACTIVE, null)), NOW);

        assertThat(decisions).extracting(retentionDecision -> retentionDecision.recordId(), retentionDecision -> retentionDecision.outcome())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(OLD, RetentionDecision.Outcome.PURGE_ELIGIBLE),
                        org.assertj.core.groups.Tuple.tuple(HELD, RetentionDecision.Outcome.LEGAL_HOLD),
                        org.assertj.core.groups.Tuple.tuple(RECENT, RetentionDecision.Outcome.RETAINED),
                        org.assertj.core.groups.Tuple.tuple(ACTIVE, RetentionDecision.Outcome.NOT_ARCHIVED));
        assertThat(decisions.get(0).purgeDueAt()).isEqualTo(NOW.minus(Duration.ofDays(1)));
        assertThat(decisions.get(2).purgeDueAt()).isEqualTo(NOW.plus(Duration.ofDays(1)));
    }

    @Test
    void theDueInstantItselfIsEligible() {
        when(policies.effectiveDays(TENANT)).thenReturn(Map.of(RetentionRecordType.DEAL, 90));
        when(holds.heldRecordIds(eq(TENANT), eq(RetentionRecordType.DEAL), anyCollection())).thenReturn(Set.of());

        List<RetentionDecision> decisions = new RetentionEvaluator(policies, holds).evaluate(TENANT, List.of(
                new RetentionCandidate(RetentionRecordType.DEAL, OLD, NOW.minus(Duration.ofDays(90)))), NOW);

        assertThat(decisions).singleElement()
                .extracting(retentionDecision -> retentionDecision.outcome()).isEqualTo(RetentionDecision.Outcome.PURGE_ELIGIBLE);
    }

    @Test
    void noCandidatesNeedNoLookups() {
        assertThat(new RetentionEvaluator(policies, holds).evaluate(TENANT, List.of(), NOW)).isEmpty();
    }
}
