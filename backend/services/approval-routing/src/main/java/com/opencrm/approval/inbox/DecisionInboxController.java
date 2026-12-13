package com.opencrm.approval.inbox;

import com.opencrm.approval.inbox.DecisionInboxModels.DecisionInboxActionResponse;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionReviewCardView;
import com.opencrm.approval.inbox.DecisionInboxModels.StaleRevisionConflictView;
import com.opencrm.approval.inbox.DecisionInboxModels.SubmitDecisionInboxActionRequest;
import com.opencrm.common.dto.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * DRG-1074 (BC-04-08, Decision N6.1..N6.3) evidence-based decision inbox REST controller.
 */
@RestController
@RequestMapping("/api/v1/approvals/decision-inbox")
public class DecisionInboxController {

    private final DecisionInboxService service;

    public DecisionInboxController(DecisionInboxService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<DecisionReviewCardView>>> listCards() {
        return ResponseEntity.ok(ApiResponse.success(service.listCards()));
    }

    @GetMapping("/{cardId}")
    public ResponseEntity<ApiResponse<DecisionReviewCardView>> getCard(@PathVariable UUID cardId) {
        return ResponseEntity.ok(ApiResponse.success(service.getCard(cardId)));
    }

    @PostMapping("/{cardId}/actions")
    public ResponseEntity<ApiResponse<DecisionInboxActionResponse>> submitAction(
            @PathVariable UUID cardId,
            @RequestBody SubmitDecisionInboxActionRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.submitAction(cardId, request)));
    }

    @ExceptionHandler(StaleDecisionCardException.class)
    public ResponseEntity<ApiResponse<StaleRevisionConflictView>> handleStaleCard(StaleDecisionCardException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.<StaleRevisionConflictView>builder()
                        .success(false)
                        .message(ex.getMessage())
                        .errorCode(DecisionInboxService.ERR_STALE_CARD_REVISION)
                        .data(ex.getConflict())
                        .build());
    }
}
