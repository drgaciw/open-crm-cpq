package com.opencrm.quote.version;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/quotes/{id}")
@RequiredArgsConstructor
@Tag(name = "Quote Versions", description = "Quote revision and version history")
public class QuoteVersionController {

    private final QuoteVersionService service;

    @PostMapping("/revise")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Freeze the quote as a read-only version and reopen it as the next draft version")
    public ApiResponse<QuoteRevisionDto> revise(@PathVariable Long id, @Valid @RequestBody ReviseQuoteRequest request) {
        return ApiResponse.success(service.revise(id, request), "Quote revised");
    }

    @GetMapping("/versions")
    @Operation(summary = "List a quote's versions, oldest first; the last entry is the working version")
    public ApiResponse<List<QuoteVersionDto>> list(@PathVariable Long id) {
        return ApiResponse.success(service.list(id));
    }

    @GetMapping("/versions/{versionNumber}")
    @Operation(summary = "Get one version of a quote")
    public ApiResponse<QuoteVersionDto> get(@PathVariable Long id, @PathVariable int versionNumber) {
        return ApiResponse.success(service.get(id, versionNumber));
    }

    @GetMapping("/versions/compare")
    @Operation(summary = "Line-level diff between two versions of a quote")
    public ApiResponse<QuoteVersionDiff> compare(@PathVariable Long id, @RequestParam int from,
                                                 @RequestParam int to) {
        return ApiResponse.success(service.compare(id, from, to));
    }
}
