package com.opencrm.pricing.continuation;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Success data of the continuation evaluation. The field names are the ones quote-service's
 * {@code ContinuationEvaluationView} binds. {@code unitRate}, {@code amount}, {@code pricebookVersion} and
 * {@code configurationHash} are absent while a line is {@code UNBOUND}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContinuationEvaluateResponse(String traceId, String policyId, String policyVersion, List<Line> lines) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Line(
            String lineRef,
            String policyDecisionId,
            String policyId,
            String policyVersion,
            String traceId,
            String productExternalId,
            String endQuantity,
            String procedureStatus,
            String inputsDigest,
            List<String> explanationCodes) {
    }
}
