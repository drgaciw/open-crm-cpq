package com.opencrm.contract.coterm;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.coterm.CoTermDtos.CandidateAgreementInput;
import com.opencrm.contract.coterm.CoTermDtos.CoTermEvaluationRequest;
import com.opencrm.contract.coterm.CoTermDtos.CoTermEvaluationResponse;
import com.opencrm.contract.coterm.CoTermDtos.CoTermLineInput;
import com.opencrm.contract.coterm.CoTermDtos.CoTermLineOutcome;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * DRG-554 deterministic co-termination policy evaluator.
 *
 * <p>Pure/stateless policy engine:
 * <ul>
 *   <li>Supports 5 closed modes ({@code LATEST_END}, {@code EARLIEST_END}, {@code NONE},
 *       {@code ALIGN_TO_AGREEMENT}, {@code ALIGN_TO_DATE}) and rate policy default
 *       {@code RATES_CARRY_FORWARD} (alternate {@code BLENDED}).</li>
 *   <li>Missing {@code coTermMode}: preserves V5 single-agreement contract-end default for 1 agreement,
 *       and fails closed with HTTP 422 {@code CO_TERM_MODE_REQUIRED} for multi-agreement changes.</li>
 *   <li>Shortening sets {@code creditWritten=false} (A4); lengthening past governing end fails closed
 *       {@code 422 CO_TERM_EXCEEDS_GOVERNING_END} (A5); invalid period end fails closed
 *       {@code 422 CO_TERM_INVALID_PERIOD_END} (OQ-554-4).</li>
 *   <li>Agreement merge / regrouping is strictly NOT selected (A6 / A7 / OQ-554-6): never merges
 *       agreements, never retargets {@code subscriptions.contract_id}, and keeps source agreements active.</li>
 * </ul>
 */
@Service
public class CoTermPolicyService {

    public static final String DEFAULT_POLICY_VERSION = "coterm-v1";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String CO_TERM_MODE_REQUIRED = "CO_TERM_MODE_REQUIRED";
    public static final String CO_TERM_ANCHOR_DATE_REQUIRED = "CO_TERM_ANCHOR_DATE_REQUIRED";
    public static final String CO_TERM_ANCHOR_AGREEMENT_REQUIRED = "CO_TERM_ANCHOR_AGREEMENT_REQUIRED";
    public static final String CO_TERM_EXCEEDS_GOVERNING_END = "CO_TERM_EXCEEDS_GOVERNING_END";
    public static final String CO_TERM_INVALID_PERIOD_END = "CO_TERM_INVALID_PERIOD_END";

    public CoTermEvaluationResponse evaluate(UUID tenantId, CoTermEvaluationRequest request) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (request == null || request.agreements() == null || request.agreements().isEmpty()) {
            throw new BusinessException("At least one candidate agreement is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        List<CandidateAgreementInput> agreements = request.agreements();
        for (CandidateAgreementInput agreement : agreements) {
            if (agreement == null || agreement.agreementId() == null || agreement.currentEndDate() == null) {
                throw new BusinessException("Each candidate agreement requires agreementId and currentEndDate",
                        HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
            }
        }

        CoTermRatePolicy ratePolicy = request.ratePolicy() != null
                ? request.ratePolicy()
                : CoTermRatePolicy.RATES_CARRY_FORWARD;
        String policyVersion = request.policyVersion() != null && !request.policyVersion().isBlank()
                ? request.policyVersion().trim()
                : DEFAULT_POLICY_VERSION;

        CoTermMode resolvedMode = request.coTermMode();
        UUID anchorAgreementId = request.anchorAgreementId();
        LocalDate anchorDate = request.anchorDate();
        LocalDate resolvedEnd;

        if (resolvedMode == null) {
            if (agreements.size() > 1) {
                throw new BusinessException(
                        "coTermMode is required when co-terminating across multiple agreements",
                        HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_MODE_REQUIRED);
            }
            // Single-agreement V5 default: preserve contract-end alignment
            CandidateAgreementInput single = agreements.getFirst();
            resolvedMode = CoTermMode.ALIGN_TO_AGREEMENT;
            anchorAgreementId = single.agreementId();
            resolvedEnd = request.governingAgreementEnd() != null
                    ? request.governingAgreementEnd()
                    : single.currentEndDate();
        } else {
            switch (resolvedMode) {
                case LATEST_END -> {
                    resolvedEnd = agreements.stream()
                            .map(candidateAgreementInput -> candidateAgreementInput.currentEndDate())
                            .max(Comparator.naturalOrder())
                            .orElseThrow();
                }
                case EARLIEST_END -> {
                    resolvedEnd = agreements.stream()
                            .map(candidateAgreementInput -> candidateAgreementInput.currentEndDate())
                            .min(Comparator.naturalOrder())
                            .orElseThrow();
                }
                case ALIGN_TO_DATE -> {
                    if (anchorDate == null) {
                        throw new BusinessException("anchorDate is required for ALIGN_TO_DATE",
                                HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_ANCHOR_DATE_REQUIRED);
                    }
                    resolvedEnd = anchorDate;
                }
                case ALIGN_TO_AGREEMENT -> {
                    if (anchorAgreementId == null) {
                        throw new BusinessException("anchorAgreementId is required for ALIGN_TO_AGREEMENT",
                                HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_ANCHOR_AGREEMENT_REQUIRED);
                    }
                    UUID targetId = anchorAgreementId;
                    Optional<CandidateAgreementInput> anchor = agreements.stream()
                            .filter(a -> targetId.equals(a.agreementId()))
                            .findFirst();
                    if (anchor.isEmpty()) {
                        throw new BusinessException(
                                "anchorAgreementId " + targetId + " must be present in candidate agreements",
                                HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_ANCHOR_AGREEMENT_REQUIRED);
                    }
                    // Deterministic: the anchor agreement must state one end date, whatever the input order
                    if (agreements.stream()
                            .filter(a -> targetId.equals(a.agreementId()))
                            .anyMatch(a -> !a.currentEndDate().equals(anchor.get().currentEndDate()))) {
                        throw new BusinessException(
                                "anchorAgreementId " + targetId + " has conflicting currentEndDate values",
                                HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
                    }
                    resolvedEnd = anchor.get().currentEndDate();
                }
                case NONE -> resolvedEnd = null;
                default -> throw new BusinessException("Unsupported coTermMode: " + resolvedMode,
                        HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
            }
        }

        if (resolvedEnd != null) {
            if (request.governingAgreementEnd() != null && resolvedEnd.isAfter(request.governingAgreementEnd())) {
                throw new BusinessException(
                        "Resolved co-term end date " + resolvedEnd + " exceeds governing agreement end "
                                + request.governingAgreementEnd(),
                        HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_EXCEEDS_GOVERNING_END);
            }
            if (Boolean.TRUE.equals(request.enforceBillingPeriodBoundary())) {
                validateBillingPeriodBoundary(resolvedEnd, agreements, request.allowedBillingPeriodEndDates());
            }
        }

        List<CoTermLineOutcome> lineOutcomes = new ArrayList<>();
        boolean anyLineShortened = false;
        if (request.lines() != null) {
            for (CoTermLineInput line : request.lines()) {
                if (line == null || line.agreementId() == null || line.currentEndDate() == null) {
                    throw new BusinessException("Each line requires agreementId and currentEndDate",
                            HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
                }
                if (!Boolean.TRUE.equals(line.includedInChange()) || resolvedEnd == null) {
                    // A3: only lines in the change move; unchanged lines stay on their existing end date
                    lineOutcomes.add(new CoTermLineOutcome(
                            line.lineRef(),
                            line.agreementId(),
                            line.currentEndDate(),
                            line.currentEndDate(),
                            false,
                            false,
                            false
                    ));
                    continue;
                }
                if (line.effectiveFrom() != null && resolvedEnd.isBefore(line.effectiveFrom())) {
                    throw new BusinessException(
                            "Resolved co-term end date " + resolvedEnd + " is before line effectiveFrom "
                                    + line.effectiveFrom(),
                            HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_INVALID_PERIOD_END);
                }
                boolean lineShortened = resolvedEnd.isBefore(line.currentEndDate());
                if (lineShortened) {
                    anyLineShortened = true;
                }
                boolean moved = !Objects.equals(line.currentEndDate(), resolvedEnd);
                // A4: shortening writes zero credit
                lineOutcomes.add(new CoTermLineOutcome(
                        line.lineRef(),
                        line.agreementId(),
                        line.currentEndDate(),
                        resolvedEnd,
                        moved,
                        lineShortened,
                        false
                ));
            }
        }

        boolean agreementShortened = resolvedEnd != null && agreements.stream()
                .anyMatch(a -> resolvedEnd.isBefore(a.currentEndDate()));
        boolean shortened = anyLineShortened || agreementShortened;

        return new CoTermEvaluationResponse(
                resolvedMode,
                ratePolicy,
                policyVersion,
                resolvedEnd,
                anchorDate,
                anchorAgreementId,
                shortened,
                false,  // A4: creditWritten=false on shortening
                false,  // A6 / OQ-554-6: agreement merge strictly NOT selected
                false,  // A6: zero subscriptions.contract_id retargeting
                true,   // A7: source agreement remains active reference
                lineOutcomes
        );
    }

    private static void validateBillingPeriodBoundary(
            LocalDate resolvedEnd,
            List<CandidateAgreementInput> agreements,
            List<LocalDate> explicitBoundaries) {
        if (explicitBoundaries != null && !explicitBoundaries.isEmpty()) {
            if (!explicitBoundaries.contains(resolvedEnd)) {
                throw new BusinessException(
                        "Resolved co-term end date " + resolvedEnd + " is not an allowed billing period end",
                        HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_INVALID_PERIOD_END);
            }
            return;
        }
        boolean isMonthEnd = resolvedEnd.equals(resolvedEnd.withDayOfMonth(resolvedEnd.lengthOfMonth()));
        boolean matchesCandidateEnd = agreements.stream()
                .anyMatch(a -> resolvedEnd.equals(a.currentEndDate()));
        if (!isMonthEnd && !matchesCandidateEnd) {
            throw new BusinessException(
                    "Resolved co-term end date " + resolvedEnd + " does not align to a billing period boundary",
                    HttpStatus.UNPROCESSABLE_CONTENT, CO_TERM_INVALID_PERIOD_END);
        }
    }
}
