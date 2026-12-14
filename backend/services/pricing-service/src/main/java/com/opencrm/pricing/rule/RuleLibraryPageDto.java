package com.opencrm.pricing.rule;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Library page. {@code distinctRuleSetCount} is the number of rule sets in the full filter, not just this page.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RuleLibraryPageDto {

    private List<RuleLibraryEntryDto> content;
    private long totalElements;
    private int totalPages;
    private int number;
    private int size;
    private long distinctRuleSetCount;
}
