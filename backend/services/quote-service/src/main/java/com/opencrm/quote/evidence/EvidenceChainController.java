package com.opencrm.quote.evidence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** GetEvidenceChain (DRG-312 / BC-20-04): read and export a quote's evidence chain. */
@RestController
@RequestMapping("/api/v1/quotes/{quoteId}/evidence-chain")
@Tag(name = "Evidence Chain", description = "Configuration, calculation, decision and document evidence for a quote")
public class EvidenceChainController {

    private final EvidenceChainService evidenceChainService;
    private final ObjectMapper exportMapper;

    public EvidenceChainController(EvidenceChainService evidenceChainService) {
        this.evidenceChainService = evidenceChainService;
        this.exportMapper = new ObjectMapper().findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(SerializationFeature.INDENT_OUTPUT);
    }

    /** Backward-compatible 1-arg Java entrypoint delegating to default unversioned chain. */
    public ApiResponse<EvidenceChainDto> get(Long quoteId) {
        return get(quoteId, null);
    }

    @GetMapping
    @Operation(summary = "GetEvidenceChain",
            description = "Ordered configuration -> calculation -> decision -> document evidence with links to "
                    + "traces and decisions; optional ?version= returns revision-bound advisory evidence without invoking any evaluator")
    public ApiResponse<EvidenceChainDto> get(
            @PathVariable Long quoteId,
            @RequestParam(name = "version", required = false) Integer version) {
        if (version != null) {
            return ApiResponse.success(evidenceChainService.getEvidenceChainForRevision(quoteId, version));
        }
        return ApiResponse.success(evidenceChainService.getEvidenceChain(quoteId));
    }

    @GetMapping("/export")
    @Operation(summary = "Export the evidence chain", description = "format=json (default) or format=pdf, as a download")
    public ResponseEntity<byte[]> export(@PathVariable Long quoteId,
                                         @RequestParam(defaultValue = "json") String format) {
        String normalized = format.toLowerCase(Locale.ROOT);
        if (!normalized.equals("json") && !normalized.equals("pdf")) {
            throw new BusinessException("Unsupported evidence chain export format: " + format,
                    HttpStatus.BAD_REQUEST, "EVIDENCE_EXPORT_FORMAT");
        }
        EvidenceChainDto chain = evidenceChainService.getEvidenceChain(quoteId);
        String baseName = "evidence-chain-" + chain.quoteNumber();
        byte[] body;
        MediaType type;
        if (normalized.equals("pdf")) {
            body = evidenceChainService.exportPdf(chain);
            type = MediaType.APPLICATION_PDF;
        } else {
            try {
                body = exportMapper.writeValueAsString(chain).getBytes(StandardCharsets.UTF_8);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Evidence chain JSON export failed for quote " + quoteId, e);
            }
            type = MediaType.APPLICATION_JSON;
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(baseName + "." + normalized).build().toString())
                .contentType(type)
                .body(body);
    }
}
