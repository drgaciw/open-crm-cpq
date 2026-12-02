package com.opencrm.pricing.rule;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Definition-time validation of rule metadata (DRG-435, BC-03-05). Pure functions; does not
 * touch DRL content or execution semantics.
 *
 * <p><b>Priority range:</b> {@value #MIN_PRIORITY}..{@value #MAX_PRIORITY} inclusive, matching the
 * {@code rules.priority} DB CHECK constraint and the request DTO bean-validation bounds. All
 * seeded rules (V2/V3) lie within 530..930.
 *
 * <p><b>Conflict policy:</b> null (defaults to {@link #DEFAULT_CONFLICT_POLICY}) or one of
 * {@link #CONFLICT_POLICIES}: the PRD default plus the strategies of the rules-engine
 * {@code ConflictResolutionStrategy}.
 *
 * <p><b>Rule conflict (conservative overlap definition):</b> two rules of the same rule set
 * conflict iff both are not DISABLED, have the identical priority, the identical
 * {@link RuleType} and an identical {@code conditionGroup} (compared after whitespace
 * normalisation; two blank/absent condition groups are identical because both are unscoped and
 * therefore overlap everything). Rules whose condition groups merely differ are never reported,
 * even if they could overlap semantically, because condition groups are opaque here (no SpEL /
 * structural analysis).
 */
public final class RuleDefinitionValidator {

    public static final int MIN_PRIORITY = 100;
    public static final int MAX_PRIORITY = 1000;
    public static final String DEFAULT_CONFLICT_POLICY = "HIGHEST_PRIORITY_THEN_IMPACT";
    public static final Set<String> CONFLICT_POLICIES = Set.of(
            DEFAULT_CONFLICT_POLICY, "HIGHEST_PRIORITY", "HIGHEST_IMPACT", "LEXICAL");

    public static final String CODE_CONFLICT = "RULE_CONFLICT";
    public static final String CODE_POLICY_INVALID = "RULE_CONFLICT_POLICY_INVALID";
    public static final String CODE_PRIORITY_INVALID = "RULE_PRIORITY_INVALID";

    private RuleDefinitionValidator() {
    }

    /** Rejects out-of-range priority (400 RULE_PRIORITY_INVALID) and unknown policy (400 RULE_CONFLICT_POLICY_INVALID). */
    public static void validateMetadata(Integer priority, String conflictPolicy) {
        if (priority != null && (priority < MIN_PRIORITY || priority > MAX_PRIORITY)) {
            throw new BusinessException(
                    "Rule priority must be between " + MIN_PRIORITY + " and " + MAX_PRIORITY + ": " + priority,
                    HttpStatus.BAD_REQUEST, CODE_PRIORITY_INVALID);
        }
        if (conflictPolicy != null && !CONFLICT_POLICIES.contains(conflictPolicy)) {
            throw new BusinessException(
                    "Unknown conflict policy '" + conflictPolicy + "'. Allowed: " + new TreeSet<>(CONFLICT_POLICIES),
                    HttpStatus.BAD_REQUEST, CODE_POLICY_INVALID);
        }
    }

    /** True when the two rules conflict under the definition in the class javadoc. */
    public static boolean conflicts(Rule a, Rule b) {
        return a.getStatus() != RuleStatus.DISABLED
                && b.getStatus() != RuleStatus.DISABLED
                && a.getPriority() != null && a.getPriority().equals(b.getPriority())
                && a.getRuleType() != null && a.getRuleType() == b.getRuleType()
                && normalize(a.getConditionGroup()).equals(normalize(b.getConditionGroup()));
    }

    /** Throws 422 RULE_CONFLICT if {@code candidate} conflicts with any other rule (itself excluded by identity/id). */
    public static void assertNoConflict(Rule candidate, List<Rule> siblings) {
        for (Rule other : siblings) {
            if (other == candidate || (other.getId() != null && other.getId().equals(candidate.getId()))) {
                continue;
            }
            if (conflicts(candidate, other)) {
                throw conflict(candidate, other);
            }
        }
    }

    /** Pairwise check of a whole rule set; throws 422 RULE_CONFLICT on the first conflicting pair. */
    public static void assertNoConflicts(List<Rule> rules) {
        for (int i = 0; i < rules.size(); i++) {
            for (int j = i + 1; j < rules.size(); j++) {
                if (conflicts(rules.get(i), rules.get(j))) {
                    throw conflict(rules.get(i), rules.get(j));
                }
            }
        }
    }

    private static BusinessException conflict(Rule a, Rule b) {
        return new BusinessException(
                "Rule '" + a.getName() + "' conflicts with rule '" + b.getName() + "': same priority "
                        + a.getPriority() + ", rule type " + a.getRuleType() + " and condition group",
                HttpStatus.UNPROCESSABLE_CONTENT, CODE_CONFLICT);
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }
}
