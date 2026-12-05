package com.opencrm.crm.retention;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ApplyRetentionPolicy, evaluation only (DRG-313 AC1 and AC2). Given candidate records, it reports which a purge
 * may remove, which are still inside their window, and which an active legal hold excludes. It reads policies and
 * holds and writes nothing. There is no purge executor in this change; enabling one is an owner gate (G03), and
 * running it against real data is G04.
 */
@Service
public class RetentionEvaluator {

    private final RetentionPolicyService policies;
    private final LegalHoldService holds;

    public RetentionEvaluator(RetentionPolicyService policies, LegalHoldService holds) {
        this.policies = policies;
        this.holds = holds;
    }

    @Transactional(readOnly = true)
    public List<RetentionDecision> evaluate(String tenant, Collection<RetentionCandidate> candidates, Instant now) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<RetentionRecordType, Integer> days = policies.effectiveDays(tenant);
        Map<RetentionRecordType, List<String>> idsByType = new EnumMap<>(RetentionRecordType.class);
        for (RetentionCandidate candidate : candidates) {
            idsByType.computeIfAbsent(candidate.recordType(), type -> new ArrayList<>()).add(candidate.recordId());
        }
        Map<RetentionRecordType, Set<String>> held = new EnumMap<>(RetentionRecordType.class);
        idsByType.forEach((type, ids) -> held.put(type, holds.heldRecordIds(tenant, type, ids)));

        List<RetentionDecision> decisions = new ArrayList<>(candidates.size());
        for (RetentionCandidate candidate : candidates) {
            decisions.add(decide(candidate, days, held, now));
        }
        return decisions;
    }

    private static RetentionDecision decide(RetentionCandidate candidate, Map<RetentionRecordType, Integer> days,
                                            Map<RetentionRecordType, Set<String>> held, Instant now) {
        RetentionRecordType type = candidate.recordType();
        Instant dueAt = candidate.archivedAt() == null ? null : candidate.archivedAt().plus(Duration.ofDays(
                days.getOrDefault(type, RetentionPolicyService.DEFAULT_RETENTION_DAYS)));
        RetentionDecision.Outcome outcome;
        if (held.getOrDefault(type, Set.of()).contains(candidate.recordId())) {
            outcome = RetentionDecision.Outcome.LEGAL_HOLD;
        } else if (dueAt == null) {
            outcome = RetentionDecision.Outcome.NOT_ARCHIVED;
        } else if (now.isBefore(dueAt)) {
            outcome = RetentionDecision.Outcome.RETAINED;
        } else {
            outcome = RetentionDecision.Outcome.PURGE_ELIGIBLE;
        }
        return new RetentionDecision(type, candidate.recordId(), outcome, dueAt);
    }
}
