package com.opencrm.order.saga.model;

/**
 * Contract for any saga step definition enforced by the ADR-025 / ADR-027 fitness functions.
 */
public interface SagaStepDefinition {

    String stepName();

    StepClass stepClass();

    String forwardCommand();

    /** Required non-blank when {@link #stepClass()} is {@link StepClass#COMPENSATABLE}; null otherwise. */
    String compensationCommand();

    boolean conditional();
}
