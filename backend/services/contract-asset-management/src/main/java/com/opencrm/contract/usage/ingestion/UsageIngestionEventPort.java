package com.opencrm.contract.usage.ingestion;

import com.opencrm.common.event.dto.UsageIngestedEvent;

/**
 * Locked Wave 09 -> Wave 10 event publication seam for {@code DRG-470} ({@code UsageIngested}).
 *
 * <p>In Wave 09, {@code USAGE_INGESTED_V1} remains {@code Status.RESERVED}, so the default bean is
 * {@link LoggingUsageIngestionEventPort}. In Wave 10, promoting {@code USAGE_INGESTED_V1} to
 * {@code PUBLISHED} binds an {@code OutboxUsageIngestionEventPublisher} bean that overrides the default.</p>
 */
public interface UsageIngestionEventPort {

    void publishIngested(UsageIngestedEvent event);
}
