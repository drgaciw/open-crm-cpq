package com.opencrm.order.saga.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Quote-to-Revenue (SAGA-01) saga definition, ordering, reverse-compensation planner, and ADR-027 invariant validator.
 */
public final class Q2rSagaDefinition {

    public static final String SAGA_TYPE = "QUOTE_TO_REVENUE";

    private static final List<Q2rSagaStep> ORDERED_STEPS = List.of(
            Q2rSagaStep.CREATE_CONTRACT,
            Q2rSagaStep.SUBMIT_ORDER,
            Q2rSagaStep.CREATE_BILLING_SCHEDULE,
            Q2rSagaStep.IDENTIFY_OBLIGATIONS
    );

    private Q2rSagaDefinition() {
    }

    public static List<Q2rSagaStep> steps() {
        return ORDERED_STEPS;
    }

    public static Q2rSagaStep firstApplicableStep(boolean contractRequired) {
        return contractRequired ? Q2rSagaStep.CREATE_CONTRACT : Q2rSagaStep.SUBMIT_ORDER;
    }

    public static Optional<Q2rSagaStep> nextStep(Q2rSagaStep current) {
        int index = ORDERED_STEPS.indexOf(current);
        if (index < 0 || index + 1 >= ORDERED_STEPS.size()) {
            return Optional.empty();
        }
        return Optional.of(ORDERED_STEPS.get(index + 1));
    }

    /**
     * Computes the ordered reverse compensation plan starting from {@code failedOrTimedOutStep} (per ADR-027 D-01:
     * a timed-out or failed compensatable step is compensated too, followed by earlier completed compensatable steps
     * in reverse execution order), excluding steps already compensated or skipped.
     */
    public static List<Q2rSagaStep> compensationPlan(
            Q2rSagaStep failedOrTimedOutStep,
            List<Q2rSagaStep> completedSteps,
            List<Q2rSagaStep> compensatedSteps
    ) {
        List<Q2rSagaStep> plan = new ArrayList<>();
        if (failedOrTimedOutStep != null
                && failedOrTimedOutStep.stepClass() == StepClass.COMPENSATABLE
                && !compensatedSteps.contains(failedOrTimedOutStep)) {
            plan.add(failedOrTimedOutStep);
        }
        for (int i = completedSteps.size() - 1; i >= 0; i--) {
            Q2rSagaStep candidate = completedSteps.get(i);
            if (candidate.stepClass() == StepClass.COMPENSATABLE
                    && !compensatedSteps.contains(candidate)
                    && !plan.contains(candidate)) {
                plan.add(candidate);
            }
        }
        return List.copyOf(plan);
    }

    /**
     * Computes the next uncompensated compensatable step to undo after {@code justCompensated} succeeded,
     * walking {@code completedSteps} in reverse order.
     */
    public static Optional<Q2rSagaStep> nextCompensationStep(
            Q2rSagaStep justCompensated,
            List<Q2rSagaStep> completedSteps,
            List<Q2rSagaStep> compensatedSteps
    ) {
        int justIdx = ORDERED_STEPS.indexOf(justCompensated);
        for (int i = completedSteps.size() - 1; i >= 0; i--) {
            Q2rSagaStep candidate = completedSteps.get(i);
            int candidateIdx = ORDERED_STEPS.indexOf(candidate);
            if (candidateIdx < justIdx
                    && candidate.stepClass() == StepClass.COMPENSATABLE
                    && !compensatedSteps.contains(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /**
     * Validates ADR-025 / ADR-027 step-class invariants for any list of step definitions.
     * Fails with {@link IllegalStateException} if any step lacks a {@link StepClass}, lacks a forward command,
     * is {@link StepClass#COMPENSATABLE} without a compensation command, or if a {@link StepClass#COMPENSATABLE}
     * step appears after a {@link StepClass#PIVOT}.
     */
    public static void validateStepDefinitions(List<? extends SagaStepDefinition> definitions) {
        if (definitions == null || definitions.isEmpty()) {
            throw new IllegalStateException("Saga definition must declare at least one step");
        }
        boolean pivotSeen = false;
        for (SagaStepDefinition step : definitions) {
            if (step == null) {
                throw new IllegalStateException("Saga definition contains null step");
            }
            if (step.stepName() == null || step.stepName().isBlank()) {
                throw new IllegalStateException("Saga step must declare a non-blank name");
            }
            if (step.stepClass() == null) {
                throw new IllegalStateException("Saga step " + step.stepName() + " must declare an ADR-027 StepClass");
            }
            if (step.forwardCommand() == null || step.forwardCommand().isBlank()) {
                throw new IllegalStateException("Saga step " + step.stepName() + " must declare a forward command");
            }
            if (step.stepClass() == StepClass.COMPENSATABLE) {
                if (step.compensationCommand() == null || step.compensationCommand().isBlank()) {
                    throw new IllegalStateException(
                            "COMPENSATABLE step " + step.stepName() + " must declare a compensation command (ADR-027 D-01)");
                }
                if (pivotSeen) {
                    throw new IllegalStateException(
                            "COMPENSATABLE step " + step.stepName() + " cannot appear after a PIVOT step (ADR-027 D-01)");
                }
            } else if (step.stepClass() == StepClass.PIVOT) {
                if (pivotSeen) {
                    throw new IllegalStateException("Saga definition declares more than one PIVOT step");
                }
                pivotSeen = true;
            }
        }
    }
}
