package com.opencrm.document.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.document.domain.*;
import com.opencrm.document.dto.*;
import com.opencrm.document.event.DocumentRenderedEventPublisher;
import com.opencrm.document.render.*;
import com.opencrm.document.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DRG-456 / BC-06-03. RenderDocument and GetRendition. A rendered file is stored once with its SHA-256; a repeat of the
 * same request returns it, and different figures for the same quote version, locale and format are a conflict.
 */
@Service
@RequiredArgsConstructor
public class RenditionRenderService {

    static final String CALLER_SUPPLIED = "CALLER_SUPPLIED";

    private static final ObjectMapper SNAPSHOT_JSON = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private final DocumentRenditionRepository renditions;
    private final RenditionSelectedClauseRepository selectedClauses;
    private final DocumentGenerationJobRepository jobs;
    private final RenditionFileRepository files;
    private final DocumentRenderedEventPublisher events;
    private final ClauseTenant tenant;
    private final QuoteDocumentComposer composer;
    private final PdfDocumentRenderer pdf;
    private final DocxDocumentRenderer docx;

    public record RenderedContent(String fileName, String mediaType, String sha256, byte[] bytes) {
    }

    @Transactional
    public RenderedFileDto render(Long renditionId, RenderDocumentRequest request) {
        String tenantId = tenant.requiredTenant();
        String actor = tenant.requiredActor();
        // Locked before the lookup below: an overlapping identical request waits here and then finds the stored file.
        DocumentRendition rendition = renditions.lockByIdAndTenantId(renditionId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentRendition", renditionId));
        DocumentGenerationJob job = jobs.findById(rendition.getJobId())
                .orElseThrow(() -> new ResourceNotFoundException("DocumentGenerationJob", rendition.getJobId()));
        if (job.getDocumentType() != DocumentType.QUOTE_PDF) {
            throw new BusinessException("Only quote renditions can be rendered",
                    HttpStatus.UNPROCESSABLE_CONTENT, "UNSUPPORTED_DOCUMENT_TYPE");
        }
        String snapshot = json(request.quote());
        String snapshotHash = sha256(snapshot.getBytes(StandardCharsets.UTF_8));
        var existing = files.findByRenditionIdAndTenantIdAndQuoteVersionAndLocaleAndFormat(
                renditionId, tenantId, request.quoteVersion(), request.locale(), request.format());
        if (existing.isPresent()) {
            if (existing.get().getSnapshotSha256().equals(snapshotHash)) {
                return toDto(existing.get());
            }
            throw new BusinessException("This quote version, locale and format is already rendered with other content",
                    HttpStatus.CONFLICT, "RENDITION_IMMUTABLE");
        }
        List<SelectedClauseDto> clauses = selectedClauses
                .findByRenditionIdAndTenantIdOrderBySortOrderAscClauseKeyAsc(renditionId, tenantId).stream()
                .map(s -> new SelectedClauseDto(s.getClauseId(), s.getClauseVersionId(), s.getClauseKey(),
                        s.getVersionNumber(), s.getTitle(), s.getBodyContent(), s.getSortOrder()))
                .toList();
        QuoteDocumentModel model = composer.compose(
                request.quoteVersion(), request.locale(), request.quote(), clauses);
        byte[] content = request.format() == RenditionFormat.PDF ? pdf.render(model) : docx.render(model);
        RenditionFile file = files.saveAndFlush(RenditionFile.builder()
                .tenantId(tenantId).renditionId(renditionId).quoteId(job.getQuoteId())
                .quoteVersion(request.quoteVersion()).locale(request.locale()).format(request.format())
                .snapshotSource(CALLER_SUPPLIED).snapshotJson(snapshot).snapshotSha256(snapshotHash)
                .content(content).sha256(sha256(content)).sizeBytes(content.length)
                .renderedBy(actor).renderedAt(Instant.now().truncatedTo(ChronoUnit.MICROS))
                .build());
        events.documentRendered(file);
        return toDto(file);
    }

    @Transactional(readOnly = true)
    public List<RenderedFileDto> list(Long renditionId) {
        String tenantId = tenant.requiredTenant();
        requireRendition(renditionId, tenantId);
        return files.findMetadata(renditionId, tenantId);
    }

    @Transactional(readOnly = true)
    public RenderedContent content(Long renditionId, Long fileId) {
        String tenantId = tenant.requiredTenant();
        requireRendition(renditionId, tenantId);
        RenditionFile file = files.findByIdAndRenditionIdAndTenantId(fileId, renditionId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("RenditionFile", fileId));
        if (!sha256(file.getContent()).equals(file.getSha256())) {
            throw new BusinessException("Stored rendition does not match its recorded hash",
                    HttpStatus.INTERNAL_SERVER_ERROR, "RENDITION_INTEGRITY");
        }
        return new RenderedContent("quote-" + file.getUuid() + "." + file.getFormat().extension(),
                file.getFormat().mediaType(), file.getSha256(), file.getContent());
    }

    private DocumentRendition requireRendition(Long id, String tenantId) {
        return renditions.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentRendition", id));
    }

    private static RenderedFileDto toDto(RenditionFile f) {
        return new RenderedFileDto(f.getId(), f.getRenditionId(), f.getQuoteId(), f.getQuoteVersion(), f.getLocale(),
                f.getFormat(), f.getSha256(), f.getSizeBytes(), f.getSnapshotSource(), f.getRenderedBy(),
                f.getRenderedAt());
    }

    private static String json(QuoteVersionSnapshot snapshot) {
        try {
            return SNAPSHOT_JSON.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new BusinessException("Invalid quote snapshot", e);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
