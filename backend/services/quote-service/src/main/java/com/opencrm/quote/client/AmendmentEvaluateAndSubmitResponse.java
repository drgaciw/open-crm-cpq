package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Result of evaluating OQ17 triggers and optionally creating a {@code CONTRACT_MODIFICATION} row.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AmendmentEvaluateAndSubmitResponse {

    private boolean approvalRequired;
    private String approvalRef;
    private Long approvalId;
    private String approvalTier;
    private String status;
    private List<String> breachTypes;
    private int supersededCount;
}
