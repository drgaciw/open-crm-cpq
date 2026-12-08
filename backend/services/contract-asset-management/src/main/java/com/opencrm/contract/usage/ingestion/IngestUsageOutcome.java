package com.opencrm.contract.usage.ingestion;

/**
 * Outcome of {@link UsageIngestionService#ingest} distinguishing initial creation ({@code HTTP 201})
 * from an idempotent replay ({@code HTTP 200}).
 */
public record IngestUsageOutcome(UsageRecordDto record, boolean created) {
}
