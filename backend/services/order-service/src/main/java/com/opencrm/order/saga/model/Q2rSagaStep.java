package com.opencrm.order.saga.model;

/**
 * Ordered Quote-to-Revenue (SAGA-01) step sequence and ADR-027 {@link StepClass} mapping (DEC-002 OD-02 Option A).
 *
 * <ol>
 *   <li>{@link #CREATE_CONTRACT} — conditional when policy requires a contract; {@link StepClass#COMPENSATABLE} with
 *       undo {@code VOID_CONTRACT}.</li>
 *   <li>{@link #SUBMIT_ORDER} — {@link StepClass#COMPENSATABLE} with undo {@code CANCEL_ORDER}.</li>
 *   <li>{@link #CREATE_BILLING_SCHEDULE} — {@link StepClass#PIVOT}; timeout/failure parks in {@code NEEDS_ATTENTION}
 *       with zero automatic rollback.</li>
 *   <li>{@link #IDENTIFY_OBLIGATIONS} — post-pivot {@link StepClass#RETRIABLE}; timeout/failure parks in
 *       {@code NEEDS_ATTENTION}.</li>
 * </ol>
 */
public enum Q2rSagaStep implements SagaStepDefinition {
    CREATE_CONTRACT(StepClass.COMPENSATABLE, "CREATE_CONTRACT", "VOID_CONTRACT", true),
    SUBMIT_ORDER(StepClass.COMPENSATABLE, "SUBMIT_ORDER", "CANCEL_ORDER", false),
    CREATE_BILLING_SCHEDULE(StepClass.PIVOT, "CREATE_BILLING_SCHEDULE", null, false),
    IDENTIFY_OBLIGATIONS(StepClass.RETRIABLE, "IDENTIFY_OBLIGATIONS", null, false);

    private final StepClass stepClass;
    private final String forwardCommand;
    private final String compensationCommand;
    private final boolean conditional;

    Q2rSagaStep(StepClass stepClass, String forwardCommand, String compensationCommand, boolean conditional) {
        this.stepClass = stepClass;
        this.forwardCommand = forwardCommand;
        this.compensationCommand = compensationCommand;
        this.conditional = conditional;
    }

    @Override
    public String stepName() {
        return name();
    }

    @Override
    public StepClass stepClass() {
        return stepClass;
    }

    @Override
    public String forwardCommand() {
        return forwardCommand;
    }

    @Override
    public String compensationCommand() {
        return compensationCommand;
    }

    @Override
    public boolean conditional() {
        return conditional;
    }
}
