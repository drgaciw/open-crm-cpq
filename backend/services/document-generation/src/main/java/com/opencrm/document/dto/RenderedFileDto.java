package com.opencrm.document.dto;

import com.opencrm.document.domain.RenditionFormat;
import java.time.Instant;

public record RenderedFileDto(Long id, Long renditionId, String quoteId, int quoteVersion, String locale,
        RenditionFormat format, String sha256, long sizeBytes, String snapshotSource, String renderedBy,
        Instant renderedAt) {
}
