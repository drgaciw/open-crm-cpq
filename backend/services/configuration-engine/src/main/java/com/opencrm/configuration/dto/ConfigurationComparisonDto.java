package com.opencrm.configuration.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * CompareConfigurations (DRG-429 / BC-02-06 AC2): the delta between two frozen configurations, each
 * identified by its {@code ConfigurationHash}. Selection deltas read from {@code fromHash} to {@code toHash}.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConfigurationComparisonDto {

    private String fromHash;
    private String toHash;
    /** {@code true} when there is no selection, catalog-version or rule-set difference. */
    private boolean identical;
    /** Option keys present only in {@code toHash}, with their values. */
    private Map<String, String> addedSelections;
    /** Option keys present only in {@code fromHash}, with their values. */
    private Map<String, String> removedSelections;
    /** Option keys present in both with different values. */
    private Map<String, ValueChange> changedSelections;
    private boolean catalogVersionChanged;
    private String fromCatalogVersion;
    private String toCatalogVersion;
    private boolean ruleSetChanged;
    private String fromRuleSetVersion;
    private String toRuleSetVersion;

    /** A single value that differs between the two configurations. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ValueChange {
        private String from;
        private String to;
    }
}
