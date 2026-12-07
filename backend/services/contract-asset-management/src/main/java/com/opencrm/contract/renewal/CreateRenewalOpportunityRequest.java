package com.opencrm.contract.renewal;

/**
 * Optional request body for {@code POST /api/v1/contracts/{contractId}/renewal-opportunity} (ADR-006; DRG-462).
 *
 * @param renewalTermMonths optional override for the renewal term length in whole months ({@code >= 1});
 *                          when {@code null}, defaults to the contract's current term length (minimum 12 months).
 */
public record CreateRenewalOpportunityRequest(Integer renewalTermMonths) {
}
