package com.opencrm.pricing.continuation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request of {@code POST /api/v1/pricing/continuation/evaluate} (DRG-609 option B, DRG-974). The field names and
 * value spellings are the ones quote-service's {@code LifecycleChangeService.pricingRequest} sends: upper-case
 * actions ({@code ADD}, {@code UPDATE}, {@code REMOVE}), semantics ({@code DELTA}, {@code ABSOLUTE}), quantities as
 * plain decimal strings and ISO dates. {@code policyAsOf}, {@code policyId} and {@code policyVersion} are the
 * optional pin fields of the accepted design; the current caller sends none of them.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ContinuationEvaluateRequest(
        String currency,
        String policyAsOf,
        String policyId,
        String policyVersion,
        @NotEmpty @Size(max = ContinuationEvaluationService.MAX_LINES) List<Line> lines) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Line(
            String lineRef,
            String action,
            String quantitySemantics,
            String startQuantity,
            String deltaQuantity,
            String endQuantity,
            String amendMode,
            String prorationMethod,
            String effectiveFrom,
            String effectiveTo,
            String productExternalId) {
    }
}
