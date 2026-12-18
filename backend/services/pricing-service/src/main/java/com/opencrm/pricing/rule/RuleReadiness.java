package com.opencrm.pricing.rule;

/**
 * Whether pricing will actually load a rule. Distinct from the stored {@link RuleStatus}.
 */
public enum RuleReadiness {
    READY,
    NOT_READY,
    INERT
}
