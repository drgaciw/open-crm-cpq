package com.opencrm.pricing.product;

/**
 * Product type classification - comprehensive list from PRD.
 */
public enum ProductType {
    // SaaS product types
    SAAS_SEAT_NAMED,
    SAAS_SEAT_CONCURRENT,
    SAAS_MAU,
    SAAS_USAGE,
    SAAS_CREDITS,
    SAAS_TIERED,
    SAAS_BASE_OVERAGE,
    SAAS_COMMITTED,
    SAAS_OUTCOME,

    // On-premise product types
    ONPREM_PERPETUAL,
    ONPREM_CORE,
    ONPREM_SERVER,
    ONPREM_CAPACITY,
    ONPREM_SITE,
    ONPREM_MODULE,
    ONPREM_MIGRATION,
    ONPREM_SUPPORT,

    // Hybrid product types
    HYBRID_BUNDLE,
    HYBRID_BRIDGE,
    HYBRID_MIGRATION_RAMP,

    // Catalog types the replica must be able to hold (product-service ProductType). Before DRG-438 a row of one of
    // these types could not even be loaded. The margin floor's scope is decided by name (MarginFloorScope).
    SAAS_USAGE_METERED,
    SAAS_FLAT_RATE,
    ONPREM_SUBSCRIPTION,
    HYBRID_PORTABLE,
    SUPPORT_BASIC,
    SUPPORT_PREMIUM,
    SUPPORT_ENTERPRISE,
    PROFESSIONAL_SERVICES,
    TRAINING,
    ADD_ON_API,
    ADD_ON_STORAGE,
    ADD_ON_ANALYTICS,
    ADD_ON_SECURITY,
    ADD_ON_INTEGRATION,
    HARDWARE,
    CUSTOM
}
