package com.opencrm.contract.usage.ingestion;

import com.opencrm.common.event.dto.UsageIngestedEvent;
import lombok.extern.slf4j.Slf4j;

/**
 * Default Wave 09 no-outbox adapter while {@code USAGE_INGESTED_V1} stays {@code Status.RESERVED}.
 * Replaced automatically in Wave 10 when an {@code OutboxUsageIngestionEventPublisher} bean is registered.
 */
@Slf4j
public class LoggingUsageIngestionEventPort implements UsageIngestionEventPort {

    @Override
    public void publishIngested(UsageIngestedEvent event) {
        log.info("UsageIngested (RESERVED port seam) recordId={} tenant={} sub={} metric={} qty={} window=[{}..{}]",
                event.usageRecordId(), event.tenantId(), event.subscriptionId(),
                event.metricCode(), event.quantity(), event.windowStart(), event.windowEnd());
    }
}
