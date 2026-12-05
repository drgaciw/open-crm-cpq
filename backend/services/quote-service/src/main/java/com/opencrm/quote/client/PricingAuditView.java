package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;

/**
 * The summary of one pricing-service {@code pricing_audit_log} row that the evidence chain (DRG-312) links to.
 * Snapshots and the compressed trace bytes are ignored: the chain links to them, it does not copy them.
 *
 * @param traceStatus {@code CAPTURED}, {@code OVERFLOW}, or null for a row written before DRG-311
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PricingAuditView(
        Long id,
        Instant executedAt,
        String configHash,
        String priceBookVersion,
        String procedureVersion,
        String traceStatus) {
}
