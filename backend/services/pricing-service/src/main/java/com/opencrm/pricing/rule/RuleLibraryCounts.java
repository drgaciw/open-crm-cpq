package com.opencrm.pricing.rule;

import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetDto;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetStatus;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shared by the set list and library. Count all non-deleted members of each displayed set. */
public record RuleLibraryCounts(long total, long active, long ready) {
    public static Long selectedSet(RuleSetRepository sets, LocalDate day) {
        // PricingExecutionService takes the first active set returned by this exact query.
        var matches = sets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(RuleSetStatus.ACTIVE, day);
        return matches.isEmpty() ? null : matches.getFirst().getId();
    }

    public static Map<Long, RuleLibraryCounts> load(RuleRepository rules, List<RuleSet> sets, LocalDate day,
            Long selectedSet, boolean linesEnabled) {
        Map<Long, RuleSet> byId = new HashMap<>();
        Map<Long, RuleLibraryCounts> counts = new HashMap<>();
        for (RuleSet set : sets) {
            byId.put(set.getId(), set);
            counts.put(set.getId(), new RuleLibraryCounts(0, 0, 0));
        }
        if (sets.isEmpty()) return counts;
        for (Rule rule : rules.findByRuleSetIdInAndDeletedFalse(sets.stream().map(RuleSet::getId).toList())) {
            Long id = rule.getRuleSetId();
            var tally = counts.get(id);
            var readiness = RuleLibraryEntries.readiness(rule, byId.get(id), day, id.equals(selectedSet), linesEnabled);
            counts.put(id, new RuleLibraryCounts(tally.total + 1,
                    tally.active + (rule.getStatus() == RuleStatus.ACTIVE ? 1 : 0),
                    tally.ready + (readiness == RuleReadiness.READY ? 1 : 0)));
        }
        return counts;
    }

    public RuleSetDto attach(RuleSetDto dto) {
        dto.setRulesInSet(total);
        dto.setActiveRulesInSet(active);
        dto.setReadyRulesInSet(ready);
        return dto;
    }
}
