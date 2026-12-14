package com.opencrm.pricing.rule;

import com.opencrm.pricing.ruleset.RuleSetStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Impact summary for a rule.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RuleImpactDto {

    private Long ruleId;
    private String ruleName;
    private RuleType ruleType;
    private RuleStatus ruleStatus;
    private Integer priority;
    private Long ruleSetId;
    private RuleSetStatus ruleSetStatus;
    private boolean activeRuleSet;
    private long totalRulesInRuleSet;
    private long activeRulesInRuleSet;
    private long pricingExecutionsWithRuleSet;
    private long pricingExecutionsWithRuleSetLast30Days;
    /**
     * {@code RULE_SET}: the counts above describe the whole rule set, not this rule alone.
     */
    private String countScope;
    private String countScopeNote;

    public static final String COUNT_SCOPE_RULE_SET = "RULE_SET";
    public static final String COUNT_SCOPE_NOTE =
            "Rule counts and pricing execution counts are for the whole rule set, not for this rule alone.";
}
