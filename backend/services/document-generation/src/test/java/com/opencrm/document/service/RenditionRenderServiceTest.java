package com.opencrm.document.service;

import static com.opencrm.document.render.RenderFixtures.snapshot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.document.domain.*;
import com.opencrm.document.dto.*;
import com.opencrm.document.event.DocumentRenderedEventPublisher;
import com.opencrm.document.render.*;
import com.opencrm.document.repository.*;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RenditionRenderServiceTest {
    @Mock DocumentRenditionRepository renditions;
    @Mock RenditionSelectedClauseRepository clauses;
    @Mock DocumentGenerationJobRepository jobs;
    @Mock RenditionFileRepository files;
    @Mock DocumentRenderedEventPublisher events;
    @Mock ClauseTenant tenant;
    RenditionRenderService service;
    final List<RenditionFile> stored = new ArrayList<>();

    @BeforeEach
    void setup() {
        service = new RenditionRenderService(renditions, clauses, jobs, files, events, tenant,
                new QuoteDocumentComposer(), new PdfDocumentRenderer(), new DocxDocumentRenderer());
        when(tenant.requiredTenant()).thenReturn("tenant-a");
        when(tenant.requiredActor()).thenReturn("seller-1");
        DocumentRendition rendition = DocumentRendition.builder().id(20L).tenantId("tenant-a").jobId(10L).build();
        when(renditions.findByIdAndTenantIdAndDeletedFalse(20L, "tenant-a")).thenReturn(Optional.of(rendition));
        when(renditions.lockByIdAndTenantId(20L, "tenant-a")).thenReturn(Optional.of(rendition));
        job(DocumentType.QUOTE_PDF);
        when(files.findByRenditionIdAndTenantIdAndQuoteVersionAndLocaleAndFormat(any(), any(), anyInt(), any(), any()))
                .thenAnswer(i -> stored.stream().findFirst());
        when(files.saveAndFlush(any())).thenAnswer(i -> {
            RenditionFile file = i.getArgument(0);
            file.setId(30L);
            stored.add(file);
            return file;
        });
    }

    private void job(DocumentType type) {
        when(jobs.findById(10L)).thenReturn(Optional.of(DocumentGenerationJob.builder().id(10L).quoteId("quote-1")
                .customerId("c-1").documentType(type).build()));
    }

    static RenderDocumentRequest request(RenditionFormat format, String description) {
        return new RenderDocumentRequest(3, "de-DE", format, snapshot("EUR", description));
    }

    static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void renderStoresBytesWithTheirHashAndEmitsOneEvent() throws Exception {
        RenderedFileDto dto = service.render(20L, request(RenditionFormat.PDF, "Lizenz"));

        RenditionFile file = stored.get(0);
        assertThat(dto.sha256()).isEqualTo(sha256(file.getContent())).hasSize(64);
        assertThat(dto.sizeBytes()).isEqualTo(file.getContent().length);
        assertThat(file.getTenantId()).isEqualTo("tenant-a");
        assertThat(dto.quoteId()).isEqualTo("quote-1");
        assertThat(dto.renderedBy()).isEqualTo("seller-1");
        assertThat(dto.snapshotSource()).isEqualTo("CALLER_SUPPLIED");
        ArgumentCaptor<RenditionFile> published = ArgumentCaptor.forClass(RenditionFile.class);
        verify(events).documentRendered(published.capture());
        assertThat(published.getValue()).isSameAs(file);
    }

    @Test
    void replayReturnsTheStoredFileWithoutASecondRowOrEvent() {
        RenderedFileDto first = service.render(20L, request(RenditionFormat.DOCX, "Lizenz"));
        RenderedFileDto second = service.render(20L, request(RenditionFormat.DOCX, "Lizenz"));

        assertThat(second).isEqualTo(first);
        verify(files, times(1)).saveAndFlush(any());
        verify(events, times(1)).documentRendered(any());
    }

    @Test
    void differentContentForTheSameVersionIsAConflict() {
        service.render(20L, request(RenditionFormat.PDF, "Lizenz"));

        assertThatThrownBy(() -> service.render(20L, request(RenditionFormat.PDF, "Anderes")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(files, times(1)).saveAndFlush(any());
    }

    @Test
    void anotherTenantsRenditionCannotBeRenderedListedOrRead() {
        when(tenant.requiredTenant()).thenReturn("tenant-b");

        assertThatThrownBy(() -> service.render(20L, request(RenditionFormat.PDF, "x")))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.list(20L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.content(20L, 30L)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(files, events);
    }

    @Test
    void onlyQuoteRenditionsCanBeRendered() {
        job(DocumentType.INVOICE);

        assertThatThrownBy(() -> service.render(20L, request(RenditionFormat.PDF, "x")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("UNSUPPORTED_DOCUMENT_TYPE"));
        verifyNoInteractions(events);
    }

    @Test
    void contentIsRefusedWhenStoredBytesNoLongerMatchTheHash() {
        service.render(20L, request(RenditionFormat.PDF, "Lizenz"));
        RenditionFile file = stored.get(0);
        file.getContent()[10] ^= 1;
        when(files.findByIdAndRenditionIdAndTenantId(30L, 20L, "tenant-a")).thenReturn(Optional.of(file));

        assertThatThrownBy(() -> service.content(20L, 30L)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("RENDITION_INTEGRITY"));
    }
}
