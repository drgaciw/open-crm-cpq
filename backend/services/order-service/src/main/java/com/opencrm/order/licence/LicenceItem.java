package com.opencrm.order.licence;

/**
 * Line-level export control input evaluated against tenant {@link LicenceRule} rows (DRG-495).
 */
public record LicenceItem(
        String productId,
        String eccn,
        String classificationCode,
        String endUse) {
}
