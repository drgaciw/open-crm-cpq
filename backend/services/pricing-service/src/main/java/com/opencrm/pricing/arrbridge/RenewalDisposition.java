package com.opencrm.pricing.arrbridge;

/**
 * DRG-575 renewal-time disposition (A1/A2/A4/A5).
 *
 * <p>Distinct from {@code quantity_semantics} and action {@code REMOVE}; nullable off renewals
 * and conversions.</p>
 */
public enum RenewalDisposition {
    RENEW,
    NON_RENEW,
    REPLACE
}
