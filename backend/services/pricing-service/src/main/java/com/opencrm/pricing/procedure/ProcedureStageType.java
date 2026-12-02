package com.opencrm.pricing.procedure;

/** The stages a pricing procedure can compose (DRG-432 / BC-03-02). */
public enum ProcedureStageType {
    LIST_PRICE,
    CONTRACTED_PRICE,
    TIER_VOLUME,
    ADJUSTMENTS,
    MARGIN_GUIDANCE
}
