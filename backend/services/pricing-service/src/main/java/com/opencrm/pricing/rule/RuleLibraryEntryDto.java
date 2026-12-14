package com.opencrm.pricing.rule;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

/**
 * One row in the cross-set pricing rule library.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RuleLibraryEntryDto {

    private Long id;
    private String uuid;
    private String name;
    private String description;
    private RuleType ruleType;
    private Integer priority;
    /** Stored lifecycle status. This is not readiness. */
    private RuleStatus status;
    private Long ruleSetId;
    private String ruleSetName;
    private RuleSetStatus ruleSetStatus;
    private long rulesInSet;
    private long activeRulesInSet;
    private long readyRulesInSet;
    private RuleReadiness readiness;
    private String readinessReason;
    private LocalDate effectiveDate;
    private LocalDate expirationDate;
    private String owner;
    private String stage;
    private List<String> applicability;
    private List<String> eligibleQuoteTypes;
    private List<String> conditions;
    private String conditionNote;
    private boolean summaryReviewed;
    private String templateId;
    private String reviewedSummary;
    private List<String> tierEffects;
    private String customDrlNote;
}
