package com.opencrm.approval.decision;

/**
 * DRG-310 / BC-20-02. What kind of commercial decision a {@link DecisionRecord} captures. Only approval decisions are
 * recorded so far; policy evaluations and pricing decisions are follow-ups.
 */
public enum DecisionType {
    APPROVAL
}
