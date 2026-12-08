package com.opencrm.contract.coterm;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DRG-554 co-termination evaluation DTOs.
 *
 * <p>Agreement merge / regrouping is strictly NOT selected (A6 / OQ-554-6): zero {@code mergedFromIds}
 * field, and every evaluation explicitly reports {@code agreementMergePerformed=false},
 * {@code subscriptionsRetargeted=false}, {@code sourceAgreementActiveReference=true}.
 */
public final class CoTermDtos {

    private CoTermDtos() {
    }

    public record CandidateAgreementInput(
            @NotNull UUID agreementId,
            @NotNull LocalDate currentEndDate
    ) {
    }

    public record CoTermLineInput(
            String lineRef,
            @NotNull UUID agreementId,
            LocalDate effectiveFrom,
            @NotNull LocalDate currentEndDate,
            Boolean includedInChange
    ) {
    }

    public record CoTermEvaluationRequest(
            CoTermMode coTermMode,
            CoTermRatePolicy ratePolicy,
            LocalDate anchorDate,
            UUID anchorAgreementId,
            LocalDate governingAgreementEnd,
            String policyVersion,
            Boolean enforceBillingPeriodBoundary,
            List<LocalDate> allowedBillingPeriodEndDates,
            @NotEmpty List<@Valid CandidateAgreementInput> agreements,
            List<@Valid CoTermLineInput> lines
    ) {
    }

    public record CoTermLineOutcome(
            String lineRef,
            UUID agreementId,
            LocalDate previousEndDate,
            LocalDate resolvedEndDate,
            boolean moved,
            boolean shortened,
            boolean creditWritten
    ) {
    }

    public record CoTermEvaluationResponse(
            CoTermMode resolvedMode,
            CoTermRatePolicy resolvedRatePolicy,
            String policyVersion,
            LocalDate resolvedCoTermEndDate,
            LocalDate anchorDate,
            UUID anchorAgreementId,
            boolean shortened,
            boolean creditWritten,
            boolean agreementMergePerformed,
            boolean subscriptionsRetargeted,
            boolean sourceAgreementActiveReference,
            List<CoTermLineOutcome> lineOutcomes
    ) {
    }
}
