package com.opencrm.document.dto;

import com.opencrm.document.domain.RenditionFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record RenderDocumentRequest(
        @NotNull @Positive Integer quoteVersion,
        @NotBlank @Size(max = 20) String locale,
        @NotNull RenditionFormat format,
        @NotNull @Valid QuoteVersionSnapshot quote) {
}
