package com.opencrm.quote.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.quote.QuoteTenantResolver;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * HTTP client for approval-routing (canonical approval writer for S2C-12).
 * <p>
 * Reads and decisions relay the user's token: approval-routing records the caller as approver and decides whether their
 * role may decide the tier (ADR-016 decisions 6 and 7). Submits (DRG-980) do not: they go with quote-service's own
 * client-credentials token and name the signed-in person as {@code actingUserId}. Its refusals (401, 403, 404, 409)
 * reach the caller with approval-routing's status, code and message instead of turning into a 502.
 */
@Slf4j
@Component
public class ApprovalRoutingClient {

    private static final ParameterizedTypeReference<ApiResponse<RoutingApprovalDto>> SINGLE =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<List<RoutingApprovalDto>>> LIST =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<List<RoutingApprovalHistoryEntry>>> HISTORY =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<RoutingApprovalHistoryEntry>> HISTORY_ENTRY =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<QuotePolicyVerdictDto>> VERDICT =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<RoutingPolicyExceptionDto>> EXCEPTION =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<List<AmendmentRoutingView>>> AMENDMENT_LIST =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<AmendmentRoutingView>> AMENDMENT =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<ApiResponse<AmendmentEvaluateAndSubmitResponse>> AMENDMENT_EVALUATE =
            new ParameterizedTypeReference<>() {};
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern AMENDMENT_QUOTE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private final RestClient approvalRoutingRestClient;
    private final RestClient approvalRoutingSubmitRestClient;
    private final CurrentActor currentActor;

    public ApprovalRoutingClient(
            @Qualifier("approvalRoutingRestClient") RestClient approvalRoutingRestClient,
            @Qualifier("approvalRoutingSubmitRestClient") RestClient approvalRoutingSubmitRestClient,
            CurrentActor currentActor) {
        this.approvalRoutingRestClient = approvalRoutingRestClient;
        this.approvalRoutingSubmitRestClient = approvalRoutingSubmitRestClient;
        this.currentActor = currentActor;
    }

    /**
     * The person who asked, as approval-routing records the requester: their Entra object id. A submit made without a
     * signed-in person is refused here. In {@code dev} mode (no verified caller anywhere) the field stays empty and
     * approval-routing records itself.
     */
    private String actingUserId() {
        Caller caller = SecurityUtils.getCurrentCaller().orElse(null);
        if (caller instanceof Caller.User user) {
            return user.actorId();
        }
        if (caller == null && currentActor.unverifiedCallersAllowed()) {
            return null;
        }
        throw new BusinessException("Submitting for approval needs a signed-in person",
                HttpStatus.FORBIDDEN, "ACTOR_REQUIRED");
    }

    public RoutingApprovalDto submit(RoutingApprovalSubmitRequest request) {
        log.debug("Submitting approval to routing for quoteId={} tier={}", request.getQuoteId(), request.getTier());
        request.setActingUserId(actingUserId());
        request.setQuoteTenantId(QuoteTenantResolver.currentTenantId());
        try {
            ApiResponse<RoutingApprovalDto> response = approvalRoutingSubmitRestClient.post()
                    .uri("/api/v1/approvals")
                    .headers(headers -> {
                        if (request.getIdempotencyKey() != null) {
                            headers.set("Idempotency-Key", request.getIdempotencyKey());
                        }
                    })
                    .body(request)
                    .retrieve()
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_SUBMIT_FAILED");
                    })
                    .onStatus(status -> status.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing submit failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_SUBMIT_FAILED"
                        );
                    })
                    .body(SINGLE);
            return requireData(response, "APPROVAL_ROUTING_SUBMIT_FAILED");
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing submit: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public QuotePolicyVerdictDto evaluateQuote(QuotePolicyEvaluationRequest request) {
        log.debug("Evaluating quote {} version {} against commercial policy", request.getQuoteId(), request.getQuoteVersion());
        try {
            ApiResponse<QuotePolicyVerdictDto> response = approvalRoutingRestClient.post()
                    .uri("/api/v1/commercial-policies/evaluate")
                    .body(request)
                    .retrieve()
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "POLICY_EVALUATION_FAILED");
                    })
                    .onStatus(status -> status.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing evaluation failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "POLICY_EVALUATION_FAILED"
                        );
                    })
                    .body(VERDICT);
            if (response == null || !response.isSuccess() || response.getData() == null
                    || response.getData().getVerdict() == null) {
                throw new BusinessException(
                        "approval-routing evaluation returned an empty verdict",
                        HttpStatus.BAD_GATEWAY,
                        "POLICY_EVALUATION_FAILED");
            }
            return response.getData();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing evaluation: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    /** Canonical RecordException write. Identity stays on the relayed token. */
    public RoutingPolicyExceptionDto recordPolicyException(RoutingRecordPolicyExceptionRequest request) {
        log.debug("Recording policy exception for quote {} version {}", request.getQuoteId(), request.getQuoteVersion());
        try {
            ApiResponse<RoutingPolicyExceptionDto> response = approvalRoutingRestClient.post()
                    .uri("/api/v1/policy-exceptions")
                    .body(request)
                    .retrieve()
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "POLICY_EXCEPTION_FAILED");
                    })
                    .onStatus(status -> status.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing exception record failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "POLICY_EXCEPTION_FAILED"
                        );
                    })
                    .body(EXCEPTION);
            if (response == null || !response.isSuccess() || response.getData() == null || response.getData().getId() == null) {
                throw new BusinessException(
                        "approval-routing exception record returned an empty body",
                        HttpStatus.BAD_GATEWAY,
                        "POLICY_EXCEPTION_FAILED");
            }
            return response.getData();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing exception record: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public RoutingApprovalDto getById(Long approvalId) {
        log.debug("Fetching approval {} from routing", approvalId);
        try {
            ApiResponse<RoutingApprovalDto> response = approvalRoutingRestClient.get()
                    .uri("/api/v1/approvals/{id}", approvalId)
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (_, _) -> {
                        throw new ResourceNotFoundException("ApprovalRequest", approvalId);
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing get failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_GET_FAILED"
                        );
                    })
                    .body(SINGLE);
            return requireData(response, "APPROVAL_ROUTING_GET_FAILED");
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing get: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public List<RoutingApprovalDto> getByQuoteId(Long quoteId) {
        log.debug("Fetching approval history for quote {} from routing", quoteId);
        try {
            ApiResponse<List<RoutingApprovalDto>> response = approvalRoutingRestClient.get()
                    .uri("/api/v1/approvals/quote/{quoteId}", quoteId)
                    .retrieve()
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing history failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_HISTORY_FAILED"
                        );
                    })
                    .body(LIST);
            if (response == null || !response.isSuccess()) {
                String message = response != null && response.getMessage() != null
                        ? response.getMessage()
                        : "approval-routing history returned an empty response";
                throw new BusinessException(message, HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_HISTORY_FAILED");
            }
            return response.getData() != null ? response.getData() : Collections.emptyList();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing history: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public List<RoutingApprovalDto> getPending() {
        log.debug("Fetching pending approvals from routing");
        try {
            ApiResponse<List<RoutingApprovalDto>> response = approvalRoutingRestClient.get()
                    .uri("/api/v1/approvals/pending")
                    .retrieve()
                    .onStatus(status -> status.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing pending failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_PENDING_FAILED"
                        );
                    })
                    .body(LIST);
            if (response == null || !response.isSuccess()) {
                String message = response != null && response.getMessage() != null
                        ? response.getMessage()
                        : "approval-routing pending returned an empty response";
                throw new BusinessException(message, HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_PENDING_FAILED");
            }
            return response.getData() != null ? response.getData() : Collections.emptyList();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing pending: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public List<RoutingApprovalDto> submitMatrix(RoutingMatrixSubmitRequest request) {
        log.debug("Submitting matrix approval for quoteId={}", request.getQuoteId());
        request.setActingUserId(actingUserId());
        try {
            ApiResponse<List<RoutingApprovalDto>> response = approvalRoutingSubmitRestClient.post()
                    .uri("/api/v1/approvals/matrix-submissions")
                    .body(request)
                    .retrieve()
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_SUBMIT_FAILED");
                    })
                    .onStatus(status -> status.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing matrix submit failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_SUBMIT_FAILED");
                    })
                    .body(LIST);
            if (response == null || !response.isSuccess() || response.getData() == null) {
                throw new BusinessException("approval-routing matrix submit returned an empty response",
                        HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_SUBMIT_FAILED");
            }
            return response.getData();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing matrix submit: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE");
        }
    }

    public List<RoutingApprovalDto> listInbox(String tier) {
        log.debug("Fetching approval inbox tier={}", tier);
        try {
            ApiResponse<List<RoutingApprovalDto>> response = approvalRoutingRestClient.get()
                    .uri(uriBuilder -> {
                        uriBuilder.path("/api/v1/approvals/inbox");
                        if (tier != null && !tier.isBlank()) {
                            uriBuilder.queryParam("tier", tier);
                        }
                        return uriBuilder.build();
                    })
                    .retrieve()
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_PENDING_FAILED");
                    })
                    .onStatus(status -> status.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing inbox failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_PENDING_FAILED");
                    })
                    .body(LIST);
            if (response == null || !response.isSuccess()) {
                throw new BusinessException("approval-routing inbox returned an empty response",
                        HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_PENDING_FAILED");
            }
            return response.getData() != null ? response.getData() : Collections.emptyList();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing inbox: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE");
        }
    }

    public RoutingApprovalDto approve(Long approvalId) {
        return approve(approvalId, null);
    }

    public RoutingApprovalDto approve(Long approvalId, String comment) {
        return approve(approvalId, comment, null);
    }

    public RoutingApprovalDto approve(Long approvalId, String comment, Long quoteVersion) {
        log.debug("Approving routing approval {}", approvalId);
        try {
            ApiResponse<RoutingApprovalDto> response = approvalRoutingRestClient.post()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path("/api/v1/approvals/{id}/approve");
                        if (comment != null && !comment.isBlank()) {
                            builder.queryParam("comment", comment);
                        }
                        if (quoteVersion != null) {
                            builder.queryParam("quoteVersion", quoteVersion);
                        }
                        return builder.build(approvalId);
                    })
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (_, _) -> {
                        throw new ResourceNotFoundException("ApprovalRequest", approvalId);
                    })
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_APPROVE_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing approve failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_APPROVE_FAILED"
                        );
                    })
                    .body(SINGLE);
            return requireData(response, "APPROVAL_ROUTING_APPROVE_FAILED");
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing approve: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public RoutingApprovalDto reject(Long approvalId, String reason) {
        return reject(approvalId, reason, null);
    }

    public RoutingApprovalDto reject(Long approvalId, String reason, Long quoteVersion) {
        log.debug("Rejecting routing approval {}", approvalId);
        String safeReason = (reason == null || reason.isBlank()) ? "Rejected via quote BFF" : reason;
        try {
            ApiResponse<RoutingApprovalDto> response = approvalRoutingRestClient.post()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder
                                .path("/api/v1/approvals/{id}/reject")
                                .queryParam("reason", safeReason);
                        if (quoteVersion != null) {
                            builder.queryParam("quoteVersion", quoteVersion);
                        }
                        return builder.build(approvalId);
                    })
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (_, _) -> {
                        throw new ResourceNotFoundException("ApprovalRequest", approvalId);
                    })
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_REJECT_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing reject failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_REJECT_FAILED"
                        );
                    })
                    .body(SINGLE);
            return requireData(response, "APPROVAL_ROUTING_REJECT_FAILED");
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing reject: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public RoutingApprovalDto escalate(Long approvalId) {
        return escalate(approvalId, null);
    }

    public RoutingApprovalDto escalate(Long approvalId, Long quoteVersion) {
        log.debug("Escalating routing approval {}", approvalId);
        try {
            ApiResponse<RoutingApprovalDto> response = approvalRoutingRestClient.post()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path("/api/v1/approvals/{id}/escalate");
                        if (quoteVersion != null) {
                            builder.queryParam("quoteVersion", quoteVersion);
                        }
                        return builder.build(approvalId);
                    })
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (_, _) -> {
                        throw new ResourceNotFoundException("ApprovalRequest", approvalId);
                    })
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_ESCALATE_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing escalate failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_ESCALATE_FAILED"
                        );
                    })
                    .body(SINGLE);
            return requireData(response, "APPROVAL_ROUTING_ESCALATE_FAILED");
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing escalate: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    /** GetApprovalHistory. Refusals (401, 403) pass through. The quote BFF has already checked the quote tenant. */
    public List<RoutingApprovalHistoryEntry> getApprovalHistory(Long quoteId) {
        log.debug("Fetching approval timeline for quote {} from routing", quoteId);
        try {
            ApiResponse<List<RoutingApprovalHistoryEntry>> response = approvalRoutingRestClient.get()
                    .uri("/api/v1/approvals/quote/{quoteId}/history", quoteId)
                    .retrieve()
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_HISTORY_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing history failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_HISTORY_FAILED"
                        );
                    })
                    .body(HISTORY);
            if (response == null || !response.isSuccess()) {
                String message = response != null && response.getMessage() != null
                        ? response.getMessage()
                        : "approval-routing history returned an empty response";
                throw new BusinessException(message, HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_HISTORY_FAILED");
            }
            return response.getData() != null ? response.getData() : Collections.emptyList();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing history: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    public RoutingApprovalHistoryEntry addComment(Long approvalId, RoutingApprovalCommentRequest request) {
        log.debug("Adding a case comment on routing approval {}", approvalId);
        try {
            ApiResponse<RoutingApprovalHistoryEntry> response = approvalRoutingRestClient.post()
                    .uri("/api/v1/approvals/{id}/comments", approvalId)
                    .body(request)
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (_, _) -> {
                        throw new ResourceNotFoundException("ApprovalRequest", approvalId);
                    })
                    .onStatus(ApprovalRoutingClient::isRefusal, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_COMMENT_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing comment failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_COMMENT_FAILED"
                        );
                    })
                    .body(HISTORY_ENTRY);
            if (response == null || !response.isSuccess() || response.getData() == null) {
                String message = response != null && response.getMessage() != null
                        ? response.getMessage()
                        : "approval-routing returned an empty comment";
                throw new BusinessException(message, HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_COMMENT_FAILED");
            }
            return response.getData();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing comment: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY,
                    "APPROVAL_ROUTING_UNAVAILABLE"
            );
        }
    }

    /**
     * DRG-560 H2: evaluate OQ17 triggers and create a {@code CONTRACT_MODIFICATION} row when they
     * fire. Uses quote-service's own token. The acting user and tenant come from the signed-in
     * person, never from a client-supplied tier or trigger.
     */
    public AmendmentEvaluateAndSubmitResponse evaluateAndSubmitAmendment(
            AmendmentEvaluateAndSubmitRequest request) {
        if (request == null || request.getQuoteId() == null
                || !AMENDMENT_QUOTE_ID_PATTERN.matcher(request.getQuoteId()).matches()) {
            throw new BusinessException(
                    "quoteId must match ^[A-Za-z0-9_-]{1,64}$",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_AMENDMENT_APPROVAL_REQUEST");
        }
        request.setActingUserId(actingUserId());
        request.setQuoteTenantId(QuoteTenantResolver.currentTenantId());
        try {
            ApiResponse<AmendmentEvaluateAndSubmitResponse> response = approvalRoutingSubmitRestClient.post()
                    .uri("/api/v1/amendment-approvals/evaluate-and-submit")
                    .body(request)
                    .retrieve()
                    .onStatus(status -> status.value() == 503, (_, _) -> {
                        throw new BusinessException(
                                "approval-routing is unavailable",
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "APPROVAL_ROUTING_UNAVAILABLE");
                    })
                    .onStatus(ApprovalRoutingClient::passThrough, (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_AMENDMENT_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing evaluate-and-submit failed with HTTP "
                                        + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_AMENDMENT_FAILED");
                    })
                    .body(AMENDMENT_EVALUATE);
            if (response == null || !response.isSuccess() || response.getData() == null) {
                throw new BusinessException(
                        "approval-routing evaluate-and-submit returned an empty response",
                        HttpStatus.BAD_GATEWAY,
                        "APPROVAL_ROUTING_AMENDMENT_FAILED");
            }
            return response.getData();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException(
                    "Failed to call approval-routing evaluate-and-submit: " + ex.getMessage(),
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "APPROVAL_ROUTING_UNAVAILABLE");
        }
    }

    public List<AmendmentRoutingView> listAmendmentApprovals(String quoteId) {
        if (quoteId == null || !AMENDMENT_QUOTE_ID_PATTERN.matcher(quoteId).matches()) {
            throw new BusinessException(
                    "quoteId must match ^[A-Za-z0-9_-]{1,64}$",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_AMENDMENT_APPROVAL_REQUEST");
        }
        try {
            ApiResponse<List<AmendmentRoutingView>> response = approvalRoutingSubmitRestClient.get()
                    .uri("/api/v1/amendment-approvals/quote/{quoteId}", quoteId)
                    .retrieve()
                    .onStatus(status -> passThrough(status), (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_AMENDMENT_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing amendment list failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_AMENDMENT_FAILED");
                    })
                    .body(AMENDMENT_LIST);
            if (response == null || !response.isSuccess()) {
                throw new BusinessException("approval-routing amendment list returned an empty response",
                        HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_AMENDMENT_FAILED");
            }
            return response.getData() != null ? response.getData() : List.of();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException("Failed to call approval-routing amendment list",
                    HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_UNAVAILABLE");
        }
    }

    public AmendmentRoutingView approveAmendment(Long approvalId, String comment, String actingUserId) {
        return decide("approve", approvalId, comment, null, actingUserId);
    }

    public AmendmentRoutingView rejectAmendment(Long approvalId, String reason, String comment, String actingUserId) {
        return decide("reject", approvalId, comment, reason, actingUserId);
    }

    private AmendmentRoutingView decide(
            String action, Long approvalId, String comment, String reason, String actingUserId) {
        try {
            ApiResponse<AmendmentRoutingView> response = approvalRoutingSubmitRestClient.post()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path("/api/v1/amendment-approvals/{id}/" + action);
                        if (actingUserId != null && !actingUserId.isBlank()) {
                            builder.queryParam("actingUserId", actingUserId);
                        }
                        return builder.build(approvalId);
                    })
                    .body(new AmendmentDecisionBody(comment, reason))
                    .retrieve()
                    .onStatus(status -> passThrough(status), (_, res) -> {
                        throw refusal(res, "APPROVAL_ROUTING_AMENDMENT_FAILED");
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, res) -> {
                        throw new BusinessException(
                                "approval-routing amendment decision failed with HTTP " + res.getStatusCode().value(),
                                HttpStatus.BAD_GATEWAY,
                                "APPROVAL_ROUTING_AMENDMENT_FAILED");
                    })
                    .body(AMENDMENT);
            if (response == null || !response.isSuccess() || response.getData() == null) {
                throw new BusinessException("approval-routing amendment decision returned an empty response",
                        HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_AMENDMENT_FAILED");
            }
            return response.getData();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException("Failed to call approval-routing amendment decision",
                    HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_UNAVAILABLE");
        }
    }

    /** Comment and reason stay out of the request URL. */
    private record AmendmentDecisionBody(String comment, String reason) {
    }

    private static boolean passThrough(HttpStatusCode status) {
        int code = status.value();
        return isRefusal(status) || code == 422 || code == 502;
    }

    private static RoutingApprovalDto requireData(ApiResponse<RoutingApprovalDto> response, String errorCode) {
        if (response == null || !response.isSuccess() || response.getData() == null) {
            String message = response != null && response.getMessage() != null
                    ? response.getMessage()
                    : "approval-routing returned an empty response";
            throw new BusinessException(message, HttpStatus.BAD_GATEWAY, errorCode);
        }
        return response.getData();
    }

    /**
     * 401, 403, 404 and 409 are approval-routing's decisions about the caller or the request, not a gateway failure.
     * A 404 is how approval-routing hides a quote or case in another tenant, so it must stay a 404 here (DRG-960).
     * Routes that map a 404 to {@link ResourceNotFoundException} register that handler first and are unchanged.
     */
    private static boolean isRefusal(HttpStatusCode status) {
        int code = status.value();
        return code == 401 || code == 403 || code == 404 || code == 409;
    }

    /** approval-routing's refusal with its status, error code and message, e.g. 403 {@code APPROVER_ROLE_REQUIRED}. */
    private static BusinessException refusal(ClientHttpResponse response, String fallbackCode) throws IOException {
        HttpStatus status = HttpStatus.valueOf(response.getStatusCode().value());
        String message = "approval-routing refused the request (HTTP " + status.value() + ")";
        String code = fallbackCode;
        try {
            JsonNode body = JSON.readTree(response.getBody());
            if (body != null && body.hasNonNull("message")) {
                message = body.get("message").asText();
            }
            if (body != null && body.hasNonNull("errorCode")) {
                code = body.get("errorCode").asText();
            }
        } catch (IOException unreadable) {
            log.debug("approval-routing refusal without a readable body", unreadable);
        }
        return new BusinessException(message, status, code);
    }
}
