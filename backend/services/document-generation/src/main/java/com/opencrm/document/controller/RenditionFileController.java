package com.opencrm.document.controller;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.document.dto.RenderDocumentRequest;
import com.opencrm.document.dto.RenderedFileDto;
import com.opencrm.document.service.RenditionRenderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/documents/renditions/{renditionId}/files")
@Tag(name = "Rendition Files", description = "Immutable PDF and DOCX renderings of a quote version per locale")
public class RenditionFileController {

    private final RenditionRenderService service;

    @PostMapping
    @Operation(summary = "RenderDocument: render a quote version as PDF or DOCX in a locale")
    public ApiResponse<RenderedFileDto> render(@PathVariable Long renditionId,
            @Valid @RequestBody RenderDocumentRequest request) {
        return ApiResponse.success(service.render(renditionId, request));
    }

    @GetMapping
    @Operation(summary = "GetRendition: list the rendered files and their hashes")
    public ApiResponse<List<RenderedFileDto>> list(@PathVariable Long renditionId) {
        return ApiResponse.success(service.list(renditionId));
    }

    @GetMapping("/{fileId}/content")
    @Operation(summary = "GetRendition: download a rendered file")
    public ResponseEntity<byte[]> content(@PathVariable Long renditionId, @PathVariable Long fileId) {
        var file = service.content(renditionId, fileId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .header("X-Content-SHA256", file.sha256())
                .body(file.bytes());
    }
}
