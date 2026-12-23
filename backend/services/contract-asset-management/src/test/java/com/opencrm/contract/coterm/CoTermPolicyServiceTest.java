package com.opencrm.contract.coterm;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.coterm.CoTermDtos.CandidateAgreementInput;
import com.opencrm.contract.coterm.CoTermDtos.CoTermEvaluationRequest;
import com.opencrm.contract.coterm.CoTermDtos.CoTermEvaluationResponse;
import com.opencrm.contract.coterm.CoTermDtos.CoTermLineInput;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.lang.reflect.Modifier;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for DRG-554 {@link CoTermPolicyService}.
 */
@Tag("unit")
class CoTermPolicyServiceTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID AGR_A = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID AGR_B = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private final CoTermPolicyService service = new CoTermPolicyService();

    @Test
    void supportsAllFiveModesRatePoliciesAndAgreementMergeStrictlyNotSelected() {
        List<CandidateAgreementInput> two = List.of(
                new CandidateAgreementInput(AGR_A, LocalDate.of(2026, 9, 30)),
                new CandidateAgreementInput(AGR_B, LocalDate.of(2026, 12, 31)));

        // LATEST_END + default RATES_CARRY_FORWARD
        CoTermEvaluationResponse latest = service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.LATEST_END, null, null, null, LocalDate.of(2027, 12, 31),
                null, false, null, two, List.of(
                        new CoTermLineInput("L1", AGR_A, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 9, 30), true),
                        new CoTermLineInput("L2", AGR_A, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 9, 30), false))));
        assertThat(latest.resolvedMode()).isEqualTo(CoTermMode.LATEST_END);
        assertThat(latest.resolvedRatePolicy()).isEqualTo(CoTermRatePolicy.RATES_CARRY_FORWARD);
        assertThat(latest.resolvedCoTermEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(latest.agreementMergePerformed()).isFalse();
        assertThat(latest.subscriptionsRetargeted()).isFalse();
        assertThat(latest.sourceAgreementActiveReference()).isTrue();
        // A3: only L1 (includedInChange=true) moved; L2 stayed on 2026-09-30
        assertThat(latest.lineOutcomes().get(0).moved()).isTrue();
        assertThat(latest.lineOutcomes().get(0).resolvedEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(latest.lineOutcomes().get(1).moved()).isFalse();
        assertThat(latest.lineOutcomes().get(1).resolvedEndDate()).isEqualTo(LocalDate.of(2026, 9, 30));

        // EARLIEST_END shortening sets creditWritten=false (A4)
        CoTermEvaluationResponse earliest = service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.EARLIEST_END, CoTermRatePolicy.BLENDED, null, null, null,
                "coterm-v2", false, null, two, List.of(
                        new CoTermLineInput("L-B", AGR_B, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31), true))));
        assertThat(earliest.resolvedRatePolicy()).isEqualTo(CoTermRatePolicy.BLENDED);
        assertThat(earliest.resolvedCoTermEndDate()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(earliest.shortened()).isTrue();
        assertThat(earliest.creditWritten()).isFalse();
        assertThat(earliest.lineOutcomes().getFirst().shortened()).isTrue();
        assertThat(earliest.lineOutcomes().getFirst().creditWritten()).isFalse();

        // ALIGN_TO_AGREEMENT
        CoTermEvaluationResponse alignAgr = service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.ALIGN_TO_AGREEMENT, null, null, AGR_A, null, null, false, null, two, null));
        assertThat(alignAgr.resolvedCoTermEndDate()).isEqualTo(LocalDate.of(2026, 9, 30));

        // ALIGN_TO_DATE
        CoTermEvaluationResponse alignDate = service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.ALIGN_TO_DATE, null, LocalDate.of(2026, 10, 31), null, null, null, false, null, two, null));
        assertThat(alignDate.resolvedCoTermEndDate()).isEqualTo(LocalDate.of(2026, 10, 31));

        // NONE leaves all lines unchanged
        CoTermEvaluationResponse none = service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.NONE, null, null, null, null, null, false, null, two, List.of(
                        new CoTermLineInput("L1", AGR_A, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 9, 30), true))));
        assertThat(none.resolvedCoTermEndDate()).isNull();
        assertThat(none.lineOutcomes().getFirst().moved()).isFalse();

        // Zero mergedFromIds component on response DTO
        assertThat(Arrays.stream(CoTermEvaluationResponse.class.getRecordComponents())
                .map(recordComponent -> recordComponent.getName()))
                .noneMatch(name -> name.toLowerCase().contains("mergedfrom"));
    }

    @Test
    void missingModePreservesV5SingleAgreementDefaultAndFailsClosedMultiAgreement() {
        // Single agreement -> V5 default
        CoTermEvaluationResponse single = service.evaluate(TENANT, new CoTermEvaluationRequest(
                null, null, null, null, LocalDate.of(2026, 12, 31), null, false, null,
                List.of(new CandidateAgreementInput(AGR_A, LocalDate.of(2026, 12, 31))), null));
        assertThat(single.resolvedMode()).isEqualTo(CoTermMode.ALIGN_TO_AGREEMENT);
        assertThat(single.resolvedCoTermEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));

        // Multi-agreement -> 422 CO_TERM_MODE_REQUIRED
        assertThatThrownBy(() -> service.evaluate(TENANT, new CoTermEvaluationRequest(
                null, null, null, null, null, null, false, null,
                List.of(
                        new CandidateAgreementInput(AGR_A, LocalDate.of(2026, 9, 30)),
                        new CandidateAgreementInput(AGR_B, LocalDate.of(2026, 12, 31))),
                null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(CoTermPolicyService.CO_TERM_MODE_REQUIRED);
                });
    }

    @Test
    void failsClosedWhenExceedingGoverningEndOrInvalidBillingPeriodEnd() {
        List<CandidateAgreementInput> one = List.of(new CandidateAgreementInput(AGR_A, LocalDate.of(2026, 12, 31)));

        // Exceeds governing end -> 422 CO_TERM_EXCEEDS_GOVERNING_END
        assertThatThrownBy(() -> service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.ALIGN_TO_DATE, null, LocalDate.of(2027, 3, 31), null,
                LocalDate.of(2026, 12, 31), null, false, null, one, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CoTermPolicyService.CO_TERM_EXCEEDS_GOVERNING_END));

        // Mid-month non-boundary date when boundary validation enabled -> 422 CO_TERM_INVALID_PERIOD_END
        assertThatThrownBy(() -> service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.ALIGN_TO_DATE, null, LocalDate.of(2026, 10, 15), null,
                LocalDate.of(2026, 12, 31), null, true, null, one, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CoTermPolicyService.CO_TERM_INVALID_PERIOD_END));

        // Resolved end before line effectiveFrom -> 422 CO_TERM_INVALID_PERIOD_END
        assertThatThrownBy(() -> service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.ALIGN_TO_DATE, null, LocalDate.of(2026, 5, 31), null,
                LocalDate.of(2026, 12, 31), null, false, null, one,
                List.of(new CoTermLineInput("L1", AGR_A, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31), true)))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CoTermPolicyService.CO_TERM_INVALID_PERIOD_END));
    }

    @Test
    void holdEvaluatorHoldsNoInjectedCollaborator() {
        // Hold check: persisting co_term_mode needs a named story. This covers only the evaluator;
        // it does not prove that no other class writes AmendmentDocument.coTermMode.
        assertThat(Arrays.stream(CoTermPolicyService.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers())))
                .isEmpty();
    }

    @Test
    void alignToAgreementRefusesConflictingDuplicateAnchorInEveryInputOrder() {
        CandidateAgreementInput september = new CandidateAgreementInput(AGR_A, LocalDate.of(2026, 9, 30));
        CandidateAgreementInput december = new CandidateAgreementInput(AGR_A, LocalDate.of(2026, 12, 31));

        for (List<CandidateAgreementInput> order : List.of(
                List.of(september, december), List.of(december, september))) {
            assertThatThrownBy(() -> service.evaluate(TENANT, new CoTermEvaluationRequest(
                    CoTermMode.ALIGN_TO_AGREEMENT, null, null, AGR_A, null, null, false, null, order, null)))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException be = (BusinessException) ex;
                        assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(be.getErrorCode()).isEqualTo(CoTermPolicyService.VALIDATION_ERROR);
                    });
        }
    }

    @Test
    void alignToAgreementStillResolvesIdenticalDuplicateAnchor() {
        CandidateAgreementInput september = new CandidateAgreementInput(AGR_A, LocalDate.of(2026, 9, 30));

        CoTermEvaluationResponse response = service.evaluate(TENANT, new CoTermEvaluationRequest(
                CoTermMode.ALIGN_TO_AGREEMENT, null, null, AGR_A, null, null, false, null,
                List.of(september, september), null));

        assertThat(response.resolvedCoTermEndDate()).isEqualTo(LocalDate.of(2026, 9, 30));
    }
}
