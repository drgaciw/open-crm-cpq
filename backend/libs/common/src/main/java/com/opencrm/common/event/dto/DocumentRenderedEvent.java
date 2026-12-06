package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * DRG-456 / BC-06-03. RenderDocument stored one immutable rendition file (PDF or DOCX) for a quote version and locale.
 *
 * <p>Carries identifiers and the content hash, never document content or customer data. {@code snapshotSource} states
 * where the rendered quote figures came from; {@code CALLER_SUPPLIED} means they were not verified against
 * quote-service.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.ALWAYS)
public record DocumentRenderedEvent(
        String fileId,
        String renditionId,
        String tenantId,
        String quoteId,
        Integer quoteVersion,
        String locale,
        String format,
        String sha256,
        Long sizeBytes,
        String snapshotSource,
        String renderedBy,
        Instant renderedAt) {
}
