package com.opencrm.configuration.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.common.dto.ConfigurationViolation;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * ReconfigureFrom drift report (DRG-429 / BC-02-06 AC1): how a session reconfigured from a frozen
 * {@code ConfigurationHash} differs from that frozen configuration when validated against the rule set
 * and catalog version in effect now. Computed at reconfigure time; not persisted.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConfigurationDriftDto {

    /**
     * {@code true} when the rule set or catalog version changed, or the selections no longer validate. Soft
     * violations alone (which a frozen configuration may already carry) are listed but are not drift.
     */
    private boolean drifted;
    private boolean ruleSetChanged;
    private String previousRuleSetVersion;
    private String currentRuleSetVersion;
    private boolean catalogVersionChanged;
    private String previousCatalogVersion;
    private String currentCatalogVersion;
    /** Whether the carried-over selections are valid against the current rule set (the frozen ones were). */
    private boolean validAgainstCurrentRules;
    /** Violations (hard and soft) the carried-over selections raise against the current rule set. */
    private List<ConfigurationViolation> violations;
}
