package com.opencrm.document.event;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.DocumentRenderedEvent;
import com.opencrm.document.domain.RenditionFile;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The single emitter of DocumentRendered (ADR-018 D9). Writes to the outbox in the caller's transaction. */
@Component
@RequiredArgsConstructor
public class DocumentRenderedEventPublisher {

    private final OutboxEventPublisher publisher;

    public void documentRendered(RenditionFile file) {
        DocumentRenderedEvent event = new DocumentRenderedEvent(file.getUuid(), file.getRenditionId().toString(),
                file.getTenantId(), file.getQuoteId(), file.getQuoteVersion(), file.getLocale(),
                file.getFormat().name(), file.getSha256(), file.getSizeBytes(), file.getSnapshotSource(),
                file.getRenderedBy(), file.getRenderedAt());
        publisher.publish("RenditionFile", file.getUuid(), EventContractRegistry.DOCUMENT_RENDERED_V1, event);
    }
}
