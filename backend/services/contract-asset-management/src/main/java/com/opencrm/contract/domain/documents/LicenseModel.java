package com.opencrm.contract.domain.documents;

/**
 * Sold-line licence model on {@link ContractLine} (DRG-556 / DEC-018 Adopted A1 & A2).
 * Catalog {@code ProductType} stays separate in product-service.
 */
public enum LicenseModel {
    PERPETUAL,
    TERM_LICENSE,
    MAINTENANCE,
    SUBSCRIPTION;

    /** {@code isPermanent} is true if and only if {@code licenseModel == PERPETUAL} (A2 / OQ-556-2). */
    public boolean isPermanentDefault() {
        return this == PERPETUAL;
    }
}
