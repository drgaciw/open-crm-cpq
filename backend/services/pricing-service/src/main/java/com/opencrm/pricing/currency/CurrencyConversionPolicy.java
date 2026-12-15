package com.opencrm.pricing.currency;

/**
 * Server-side authorization for one conversion using the selected rate. The policy owns
 * any age threshold and exception handling. No default approval or cutoff is supplied.
 */
@FunctionalInterface
public interface CurrencyConversionPolicy {

    enum Decision { DENY, ALLOW, REJECT_AGED, ALLOW_AGED }

    Decision evaluate(CurrencyConversionService.Request request, CurrencyConversionService.RatePin rate);
}
