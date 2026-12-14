package com.opencrm.product.sellpermission;

/**
 * Dated commercial sell-permission actions evaluated independently from product lifecycle state (DRG-418).
 */
public enum CommercialAction {
    NEW_SALES,
    RENEWAL,
    CO_TERM,
    EXPANSION,
    SUPPORT
}
