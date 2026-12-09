package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.client.RoutingMatrixSubmitRequest;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

/**
 * Quote-service BFF for the approval matrix (ADR-013). Approval rows are written only by approval-routing.
 * This class does not touch the legacy local {@code approval_requests} table.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalMatrixBff {

    private static final List<String> TIER_RANK = List.of("DEAL_DESK", "SALES_VP", "CFO");

    private final QuoteRepository quoteRepository;
    private final ApprovalRoutingClient approvalRoutingClient;
    private final QuotePolicyEvaluation policyEvaluation;

    /**
     * The verdict and breaches come from EvaluateQuote on the server (DRG-960 AC-4). The body's own verdict and
     * breaches are not read, so a caller cannot declare a quote clean or choose the matrix band. A missing evaluator
     * and a BLOCKED verdict both stop before approval-routing is called.
     */
    @Transactional
    public List<RoutingApprovalDto> submitForApproval(Long quoteId, MatrixApprovalSubmitRequest request) {
        String tenantId = currentTenant();
        Quote quote = quoteRepository.findByIdAndTenantIdAndDeletedFalse(quoteId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Quote", quoteId));
        if (quote.getStatus() != QuoteStatus.DRAFT && quote.getStatus() != QuoteStatus.IN_REVIEW
                && quote.getStatus() != QuoteStatus.PENDING_APPROVAL) {
            throw new BusinessException("Quote must be in DRAFT or IN_REVIEW to submit for approval",
                    "INVALID_STATUS_TRANSITION");
        }
        QuotePolicyVerdict verdict = policyEvaluation.evaluate(quote);
        if (!verdict.configured()) {
            throw new BusinessException("Commercial policy evaluation is not available",
                    HttpStatus.SERVICE_UNAVAILABLE, "POLICY_EVALUATOR_UNAVAILABLE");
        }
        if (verdict.refusesSubmission()) {
            throw new PolicyBlockedException(verdict.summary(), verdict.reasonCodes());
        }
        List<RoutingMatrixSubmitRequest.Breach> breaches = verdict.breaches().stream()
                .map(ApprovalMatrixBff::toRoutingBreach)
                .toList();
        List<RoutingApprovalDto> created = approvalRoutingClient.submitMatrix(RoutingMatrixSubmitRequest.builder()
                .quoteId(String.valueOf(quoteId))
                .quoteVersion(String.valueOf(quote.getVersion() == null ? 0L : quote.getVersion()))
                .verdict(verdict.verdict())
                .quoteTenantId(quote.getTenantId())
                .matrixId(request.getMatrixId())
                .breaches(breaches)
                .build());
        boolean pending = created.stream().anyMatch(row -> "PENDING".equals(row.getStatus()));
        if (pending) {
            quote.setStatus(QuoteStatus.PENDING_APPROVAL);
            quote.setApprovalState(ApprovalState.PENDING);
            quote.setApprovalTier(highestPendingTier(created));
            // The matrix route replaces any earlier single submission; its recovery sweep must not approve the quote.
            quote.setApprovalSubmissionId(null);
            quote.setApprovalSubmissionVersion(null);
            quoteRepository.save(quote);
        }
        log.info("Quote {} matrix submission forwarded to approval-routing ({} requests)", quoteId, created.size());
        return created;
    }

    @Transactional(readOnly = true)
    public List<RoutingApprovalDto> listPendingApprovals(String tier) {
        String tenantId = QuoteTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("A tenant claim is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return approvalRoutingClient.listInbox(tier).stream()
                .filter(row -> row == null || !"CONTRACT_MODIFICATION".equals(row.getApprovalType()))
                .toList();
    }

    /** The matrix band is chosen by the amount, which is the evaluated actual; a non-numeric actual (a clause) is zero. */
    private static RoutingMatrixSubmitRequest.Breach toRoutingBreach(QuotePolicyVerdict.Breach breach) {
        BigDecimal actual = decimal(breach.actual());
        return RoutingMatrixSubmitRequest.Breach.builder()
                .breachType(breach.thresholdType())
                .actual(actual)
                .limit(decimal(breach.limit()))
                .amount(actual == null ? BigDecimal.ZERO : actual)
                .clauseCode(actual == null ? breach.actual() : null)
                .build();
    }

    private static BigDecimal decimal(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException notNumeric) {
            return null;
        }
    }

    private static String currentTenant() {
        String tenantId = QuoteTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("A tenant claim is required", HttpStatus.UNAUTHORIZED, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String highestPendingTier(List<RoutingApprovalDto> created) {
        return created.stream()
                .filter(row -> "PENDING".equals(row.getStatus()))
                .map(RoutingApprovalDto::getApprovalTier)
                .filter(TIER_RANK::contains)
                .max(Comparator.comparingInt(TIER_RANK::indexOf))
                .orElse(null);
    }
}
