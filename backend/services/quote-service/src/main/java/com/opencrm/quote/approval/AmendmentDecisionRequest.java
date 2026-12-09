package com.opencrm.quote.approval;

/**
 * Comment and reason only. Tier, verdict and approver come from the server.
 */
public record AmendmentDecisionRequest(String comment, String reason) {
}
