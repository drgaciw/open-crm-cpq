package com.opencrm.contract.documents;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.security.client.OutboundAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * DRG-1007 fail-closed REST client calling {@code approval-routing}
 * {@code GET /api/v1/approvals/internal/verify?ref={ref}&tenantId={tenantId}[&type={type}][&quoteId={id}...]}.
 *
 * <p>Attaches {@link OutboundAuth#serviceToken()} per ADR-016 Decision 5, enforces short connect/read
 * timeouts, and fails closed ({@link Status#VERIFIER_UNAVAILABLE}) whenever the base URL is
 * unconfigured, the HTTP call fails or returns non-200, or the response payload is malformed.</p>
 */
@Component
public class RestApprovalRefVerifier implements ApprovalRefVerifier {

    private static final Logger log = LoggerFactory.getLogger(RestApprovalRefVerifier.class);
    static final String VERIFY_PATH = "/api/v1/approvals/internal/verify";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    private static final ParameterizedTypeReference<ApiResponse<VerifyWireResponse>> RESPONSE_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient restClient;

    @Autowired
    public RestApprovalRefVerifier(
            @Value("${opencrm.services.approval-routing.url:}") String baseUrl,
            ObjectProvider<OutboundAuth> outboundAuthProvider) {
        if (baseUrl == null || baseUrl.isBlank()) {
            this.restClient = null;
            return;
        }
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) CONNECT_TIMEOUT.toMillis());
        requestFactory.setReadTimeout((int) READ_TIMEOUT.toMillis());

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(requestFactory);
        OutboundAuth outboundAuth = outboundAuthProvider == null ? null : outboundAuthProvider.getIfAvailable();
        if (outboundAuth != null) {
            builder.requestInterceptor(outboundAuth.serviceToken());
        }
        this.restClient = builder.build();
    }

    private RestApprovalRefVerifier(RestClient restClient) {
        this.restClient = restClient;
    }

    static RestApprovalRefVerifier forRestClient(RestClient restClient) {
        return new RestApprovalRefVerifier(restClient);
    }

    @Override
    public ApprovalRefVerificationResult verify(String approvalRef, String tenantId, String expectedApprovalType,
                                                Collection<String> expectedQuoteIds) {
        if (restClient == null) {
            log.warn("ApprovalRefVerifier base URL is not configured; failing closed");
            return ApprovalRefVerificationResult.unavailable();
        }
        if (approvalRef == null || approvalRef.isBlank()) {
            return ApprovalRefVerificationResult.notFound();
        }
        if (tenantId == null || tenantId.isBlank()) {
            return ApprovalRefVerificationResult.tenantMismatch();
        }
        String trimmedRef = approvalRef.trim();
        String trimmedTenant = tenantId.trim();
        String type = expectedApprovalType == null || expectedApprovalType.isBlank() ? null : expectedApprovalType.trim();
        List<String> quoteIds = expectedQuoteIds == null ? List.of() : expectedQuoteIds.stream()
                .filter(Objects::nonNull)
                .map(text -> text.trim())
                .filter(id -> !id.isEmpty())
                .distinct()
                .toList();
        if (expectedQuoteIds != null && !expectedQuoteIds.isEmpty() && quoteIds.isEmpty()) {
            // The caller asked for a quote binding but has no usable identifier: never fall back to unscoped.
            return ApprovalRefVerificationResult.quoteMismatch(null, null);
        }

        try {
            ApiResponse<VerifyWireResponse> response = restClient.get()
                    .uri(uriBuilder -> {
                        uriBuilder.path(VERIFY_PATH)
                                .queryParam("ref", trimmedRef)
                                .queryParam("tenantId", trimmedTenant);
                        if (type != null) {
                            uriBuilder.queryParam("type", type);
                        }
                        for (String quoteId : quoteIds) {
                            uriBuilder.queryParam("quoteId", quoteId);
                        }
                        return uriBuilder.build();
                    })
                    .retrieve()
                    .body(RESPONSE_TYPE);

            if (response == null || !response.isSuccess() || response.getData() == null) {
                log.warn("Approval verification returned empty or unsuccessful envelope for ref={}", trimmedRef);
                return ApprovalRefVerificationResult.unavailable();
            }

            VerifyWireResponse data = response.getData();
            Status parsedStatus = parseStatus(data.status());
            if (parsedStatus == null) {
                log.warn("Approval verification returned unrecognized status '{}' for ref={}",
                        data.status(), trimmedRef);
                return ApprovalRefVerificationResult.unavailable();
            }

            if (parsedStatus == Status.VALID_APPROVED) {
                if (!Boolean.TRUE.equals(data.valid())) {
                    return ApprovalRefVerificationResult.unavailable();
                }
                if (data.tenantId() == null || !data.tenantId().trim().equals(trimmedTenant)) {
                    log.warn("Approval verification tenant mismatch on VALID_APPROVED for ref={}", trimmedRef);
                    return ApprovalRefVerificationResult.tenantMismatch();
                }
                if (data.approvalStatus() != null && !"APPROVED".equalsIgnoreCase(data.approvalStatus().trim())) {
                    return ApprovalRefVerificationResult.notApproved(
                            data.approvalId(), data.approvalStatus().trim(), data.tenantId().trim());
                }
                return ApprovalRefVerificationResult.validApproved(data.approvalId(), data.tenantId().trim());
            }

            return switch (parsedStatus) {
                case NOT_FOUND -> ApprovalRefVerificationResult.notFound();
                case TENANT_MISMATCH -> ApprovalRefVerificationResult.tenantMismatch();
                case NOT_APPROVED -> ApprovalRefVerificationResult.notApproved(
                        data.approvalId(), data.approvalStatus(), data.tenantId());
                case SUPERSEDED -> ApprovalRefVerificationResult.superseded(data.approvalId(), data.tenantId());
                case WRONG_TYPE -> ApprovalRefVerificationResult.wrongType(data.approvalId(), data.tenantId());
                case QUOTE_MISMATCH -> ApprovalRefVerificationResult.quoteMismatch(data.approvalId(), data.tenantId());
                case VERIFIER_UNAVAILABLE -> ApprovalRefVerificationResult.unavailable();
                default -> ApprovalRefVerificationResult.unavailable();
            };
        } catch (Exception ex) {
            log.warn("Approval verification failed closed for ref={} tenant={}: {}",
                    trimmedRef, trimmedTenant, ex.getMessage());
            return ApprovalRefVerificationResult.unavailable();
        }
    }

    private static Status parseStatus(String rawStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return null;
        }
        try {
            return Status.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record VerifyWireResponse(
            Boolean valid,
            String status,
            Long approvalId,
            String approvalStatus,
            String tenantId
    ) {
    }
}
