package com.opencrm.order.fulfillment;

import com.opencrm.order.saga.model.SagaStepDefinition;
import com.opencrm.order.saga.model.StepClass;

import java.util.List;
import java.util.Optional;

/**
 * Ordered per-line fulfillment steps declaring explicit ADR-027 {@link StepClass} classifications (DRG-466 / BC-08-03).
 *
 * <ol>
 *   <li>{@link #RESERVE_ENTITLEMENT} — {@link StepClass#COMPENSATABLE} (undo {@code RELEASE_ENTITLEMENT})</li>
 *   <li>{@link #PROVISION_TENANT_RESOURCE} — {@link StepClass#COMPENSATABLE} (undo {@code DEPROVISION_TENANT_RESOURCE})</li>
 *   <li>{@link #DISPATCH_ACTIVATION} — {@link StepClass#PIVOT} (crosses per-line Point of No Return on dispatch)</li>
 *   <li>{@link #CONFIRM_DELIVERY} — {@link StepClass#RETRIABLE} (post-PNR; failure parks in {@code NEEDS_ATTENTION})</li>
 * </ol>
 */
public enum FulfillmentStep implements SagaStepDefinition {
    RESERVE_ENTITLEMENT(StepClass.COMPENSATABLE, "RESERVE_ENTITLEMENT", "RELEASE_ENTITLEMENT"),
    PROVISION_TENANT_RESOURCE(StepClass.COMPENSATABLE, "PROVISION_TENANT_RESOURCE", "DEPROVISION_TENANT_RESOURCE"),
    DISPATCH_ACTIVATION(StepClass.PIVOT, "DISPATCH_ACTIVATION", null),
    CONFIRM_DELIVERY(StepClass.RETRIABLE, "CONFIRM_DELIVERY", null);

    private static final List<FulfillmentStep> ORDERED = List.of(values());

    private final StepClass stepClass;
    private final String forwardCommand;
    private final String compensationCommand;

    FulfillmentStep(StepClass stepClass, String forwardCommand, String compensationCommand) {
        this.stepClass = stepClass;
        this.forwardCommand = forwardCommand;
        this.compensationCommand = compensationCommand;
    }

    public static List<FulfillmentStep> orderedSteps() {
        return ORDERED;
    }

    public Optional<FulfillmentStep> nextStep() {
        int idx = ORDERED.indexOf(this);
        if (idx < 0 || idx + 1 >= ORDERED.size()) {
            return Optional.empty();
        }
        return Optional.of(ORDERED.get(idx + 1));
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
        return false;
    }
}
