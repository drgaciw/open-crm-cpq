package com.opencrm.order.saga.model;

/**
 * Direction of a saga step log entry or dispatched command.
 */
public enum SagaStepDirection {
    FORWARD,
    COMPENSATION,
    LIFECYCLE
}
