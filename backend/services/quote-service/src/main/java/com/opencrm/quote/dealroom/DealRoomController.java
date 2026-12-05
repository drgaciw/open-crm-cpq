package com.opencrm.quote.dealroom;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.quote.quote.QuoteDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * DRG-453 / BC-05-07. Authenticated deal room of one quote. There is no anonymous or external-buyer route here:
 * that needs its own identity decision (docs/plans/drg-453-buyer-deal-room-access-brief.md).
 */
@RestController
@RequestMapping("/api/v1/quotes/{quoteId}/deal-room")
@RequiredArgsConstructor
@Tag(name = "Deal Room", description = "Quote sharing, activity and acceptance capture")
public class DealRoomController {

    private final DealRoomService dealRoomService;

    @PostMapping("/share")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Share a sent quote to its deal room and issue a single-use acceptance token")
    public ApiResponse<DealRoomShareDto> share(@PathVariable Long quoteId) {
        return ApiResponse.success(dealRoomService.share(quoteId), "Quote shared to deal room");
    }

    @PostMapping("/views")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Record that the caller viewed the deal room")
    public ApiResponse<DealRoomActivityDto> recordView(@PathVariable Long quoteId) {
        return ApiResponse.success(dealRoomService.recordView(quoteId));
    }

    @PostMapping("/comments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Comment in the deal room")
    public ApiResponse<DealRoomActivityDto> comment(@PathVariable Long quoteId,
                                                    @Valid @RequestBody DealRoomCommentRequest request) {
        return ApiResponse.success(dealRoomService.comment(quoteId, request.comment()));
    }

    @GetMapping("/activity")
    @Operation(summary = "List deal room activity, newest first")
    public ApiResponse<Page<DealRoomActivityDto>> activity(@PathVariable Long quoteId,
                                                           @PageableDefault(size = 50) Pageable pageable) {
        Page<DealRoomActivityDto> page = dealRoomService.activity(quoteId, pageable);
        return ApiResponse.success(page, ApiResponse.PageInfo.builder()
                .page(page.getNumber())
                .size(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .hasNext(page.hasNext())
                .hasPrevious(page.hasPrevious())
                .build());
    }

    @PostMapping("/acceptance")
    @Operation(summary = "Capture acceptance of the shared quote with its single-use token")
    public ApiResponse<QuoteDto> captureAcceptance(@PathVariable Long quoteId,
                                                   @Valid @RequestBody CaptureAcceptanceRequest request) {
        return ApiResponse.success(dealRoomService.captureAcceptance(quoteId, request.token()), "Quote accepted");
    }
}
