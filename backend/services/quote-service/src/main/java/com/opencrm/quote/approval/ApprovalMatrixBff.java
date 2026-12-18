package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.client.RoutingMatrixSubmitRequest;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.CommercialDependencyDigest;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Quote-service BFF for the approval matrix (ADR-013). Approval rows are written only by approval-routing.
 * This class does not touch the legacy local {@code approval_requests} table.
 */
@Slf4j
@Service
public class ApprovalMatrixBff {

    private static final List<String> TIER_RANK = List.of("DEAL_DESK", "SALES_VP", "CFO");

    private final QuoteRepository quoteRepository;
    private final QuoteConfigurationPreflight configurationPreflight;
    private final ApprovalRoutingClient approvalRoutingClient;
    private final QuotePolicyEvaluation policyEvaluation;
    @org.springframework.beans.factory.annotation.Autowired
    private com.opencrm.quote.quote.QuotePoolPricing poolPricing;

    private final CurrentActor currentActor;

    @Autowired
    public ApprovalMatrixBff(
            QuoteConfigurationPreflight configurationPreflight,
            QuoteRepository quoteRepository,
            ApprovalRoutingClient approvalRoutingClient,
            QuotePolicyEvaluation policyEvaluation,
            CurrentActor currentActor) {
        this.quoteRepository = quoteRepository;
        this.configurationPreflight = configurationPreflight;
        this.approvalRoutingClient = approvalRoutingClient;
        this.policyEvaluation = policyEvaluation;
        this.currentActor = currentActor != null
                ? currentActor
                : new CurrentActor("service:quote-service", false);
    }

    public ApprovalMatrixBff(
            QuoteConfigurationPreflight configurationPreflight,
            QuoteRepository quoteRepository,
            ApprovalRoutingClient approvalRoutingClient,
            QuotePolicyEvaluation policyEvaluation) {
        this(configurationPreflight, quoteRepository, approvalRoutingClient, policyEvaluation,
                new CurrentActor("service:quote-service", false));
    }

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
        if (quote.isPriceStale() && !quote.isRampScheduleStale()) {
            throw new BusinessException("Quote pricing is stale; recalculate before continuing",
                    HttpStatus.CONFLICT, "STALE_PRICE");
        }
        // Once saved, the version and the projected tier belong to the combined matrix route.
        // Repricing that state as a new pooled submission would compare different authorities.
        if (quote.getPoolVersion() != null && quote.getStatus() == QuoteStatus.PENDING_APPROVAL) {
            throw new BusinessException("An approval route is already open for this quote",
                    HttpStatus.CONFLICT, "APPROVAL_ALREADY_OPEN");
        }
        if (quote.getStatus() != QuoteStatus.PENDING_APPROVAL) {
            configurationPreflight.validate(quote);
        }
        var pool = quote.getPoolVersion() == null ? null : poolPricing.verifySubmission(quote);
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
        String calculationDigest = quote.getCommercialDependencyDigest() != null
                && !quote.getCommercialDependencyDigest().isBlank()
                ? quote.getCommercialDependencyDigest()
                : CommercialDependencyDigest.compute(quote, quote.getLineItems());
        String submittedVersion = String.valueOf(quote.getVersion() == null ? 0L : quote.getVersion());
        List<RoutingApprovalDto> created = approvalRoutingClient.submitMatrix(RoutingMatrixSubmitRequest.builder()
                .quoteId(String.valueOf(quoteId))
                .quoteVersion(submittedVersion)
                .verdict(verdict.verdict())
                .quoteTenantId(quote.getTenantId())
                .quoteAccountId(quote.getCustomerExternalId())
                .calculationDigest(calculationDigest)
                .policyVersion(verdict.resolvedPolicyVersion())
                .matrixId(request.getMatrixId())
                .breaches(breaches)
                .poolFacts(pool == null ? null : pool.facts())
                .build());
        String pooledTier = null;
        if (pool != null) {
            var covered = created.stream()
                    .filter(row -> row != null && String.valueOf(quoteId).equals(row.getQuoteId()))
                    .filter(row -> submittedVersion.equals(row.getQuoteVersion()))
                    .filter(row -> "PENDING".equals(row.getStatus()) || "APPROVED".equals(row.getStatus()))
                    .map(RoutingApprovalDto::getApprovalTier)
                    .filter(tier -> tier != null && TIER_RANK.contains(tier)).toList();
            if (covered.size() != created.size() || !covered.containsAll(pool.requiredTiers())
                    || ("REQUIRES_APPROVAL".equals(verdict.verdict()) && covered.isEmpty())) {
                throw new BusinessException("Approval route did not cover all pool requirements",
                        HttpStatus.CONFLICT, "POOL_APPROVAL_INCOMPLETE");
            }
            pooledTier = covered.stream().max(Comparator.comparingInt(TIER_RANK::indexOf)).orElse(null);
        }
        boolean pending = created.stream().anyMatch(row -> "PENDING".equals(row.getStatus()));
        if (pending) {
            quote.setStatus(QuoteStatus.PENDING_APPROVAL);
            quote.setApprovalState(ApprovalState.PENDING);
            quote.setApprovalTier(pool == null ? highestPendingTier(created) : pooledTier);
            // The matrix route replaces any earlier single submission; its recovery sweep must not approve the quote.
            quote.setApprovalSubmissionId(null);
            quote.setApprovalSubmissionVersion(null);
            quoteRepository.save(quote);
        }
        log.info("Quote {} matrix submission forwarded to approval-routing ({} requests)", quoteId, created.size());
        return created;
    }

    @Transactional
    public List<RoutingApprovalDto> listPendingApprovals(String tier) {
        String tenantId = inboxTenant();
        enforceRequestedTierRole(tier);
        List<RoutingApprovalDto> rows = approvalRoutingClient.listInbox(tier).stream()
                .filter(row -> row == null || !"CONTRACT_MODIFICATION".equals(row.getApprovalType()))
                .toList();
        reconcileEscalatedQuoteTiers(rows, tenantId);
        return rows;
    }

    private static void enforceRequestedTierRole(String tier) {
        if (tier == null || tier.isBlank()) {
            return;
        }
        Caller caller = SecurityUtils.getCurrentCaller().orElse(null);
        if (!(caller instanceof Caller.User user)) {
            return;
        }
        String normalized = tier.trim().toUpperCase(Locale.ROOT);
        String requiredAuthority = switch (normalized) {
            case "DEAL_DESK" -> EntraRoleAuthorities.authorityFor("DealDesk");
            case "SALES_VP" -> EntraRoleAuthorities.authorityFor("SalesVP");
            case "CFO" -> EntraRoleAuthorities.authorityFor("CFO");
            default -> null;
        };
        if (requiredAuthority == null || !user.authorities().contains(requiredAuthority)) {
            throw new BusinessException("Listing a " + tier.trim() + " queue needs that approver role",
                    HttpStatus.FORBIDDEN, "APPROVER_ROLE_REQUIRED");
        }
    }

    private void reconcileEscalatedQuoteTiers(List<RoutingApprovalDto> rows, String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            // Never query or mutate quotes across tenants during unscoped dev-mode inbox reads.
            return;
        }
        Map<Long, String> highestByQuoteId = new LinkedHashMap<>();
        for (RoutingApprovalDto row : rows) {
            if (row == null || !isEscalated(row) || row.getQuoteId() == null) {
                continue;
            }
            String liveTier = normalizeTier(row.getApprovalTier());
            if (liveTier == null) {
                continue;
            }
            Long quoteId = tryParseQuoteId(row.getQuoteId());
            if (quoteId == null) {
                continue;
            }
            highestByQuoteId.merge(quoteId, liveTier, ApprovalMatrixBff::higherTier);
        }
        if (highestByQuoteId.isEmpty()) {
            return;
        }
        for (Map.Entry<Long, String> entry : highestByQuoteId.entrySet()) {
            quoteRepository.findByIdAndTenantIdAndDeletedFalse(entry.getKey(), tenantId).ifPresent(quote -> {
                if (quote.getStatus() == QuoteStatus.PENDING_APPROVAL
                        && isTierUpgrade(quote.getApprovalTier(), entry.getValue())) {
                    quote.setApprovalTier(entry.getValue());
                    quoteRepository.save(quote);
                }
            });
        }
    }

    private static boolean isEscalated(RoutingApprovalDto row) {
        return (row.getEscalatedFromTier() != null && !row.getEscalatedFromTier().isBlank())
                || row.getEscalatedAt() != null;
    }

    private static String normalizeTier(String tier) {
        if (tier == null || tier.isBlank()) {
            return null;
        }
        String normalized = tier.trim().toUpperCase(Locale.ROOT);
        return TIER_RANK.contains(normalized) ? normalized : null;
    }

    private static String higherTier(String left, String right) {
        return TIER_RANK.indexOf(right) > TIER_RANK.indexOf(left) ? right : left;
    }

    private static boolean isTierUpgrade(String currentRaw, String liveTier) {
        String current = normalizeTier(currentRaw);
        return current == null || TIER_RANK.indexOf(liveTier) > TIER_RANK.indexOf(current);
    }

    private static Long tryParseQuoteId(String quoteIdRaw) {
        if (quoteIdRaw == null || quoteIdRaw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(quoteIdRaw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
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

    /**
     * Inbox reads outside dev mode require a tenant claim; authenticated tokens lacking {@code tid} are always
     * refused with 403 {@code TENANT_REQUIRED} (DRG-993 / DRG-998). Local {@code dev} mode with no JWT permits
     * an unscoped inbox read, matching {@link ApprovalAccess#current()}.
     */
    private String inboxTenant() {
        String tenantId = QuoteTenantResolver.currentTenantId();
        if (tenantId != null && !tenantId.isBlank()) {
            return tenantId;
        }
        if (currentActor.unverifiedCallersAllowed()
                && currentActor.caller().isEmpty()
                && !hasJwtAuthentication()) {
            return null;
        }
        throw new BusinessException("A tenant claim is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
    }

    private static boolean hasJwtAuthentication() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof JwtAuthenticationToken && authentication.isAuthenticated();
    }

    /** DRG-998: authenticated tokens without a tenant claim are refused with 403 TENANT_REQUIRED (parity with DRG-993). */
    private static String currentTenant() {
        String tenantId = QuoteTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("A tenant claim is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String highestPendingTier(List<RoutingApprovalDto> created) {
        return created.stream()
                .filter(row -> "PENDING".equals(row.getStatus()))
                .map(routingApproval -> routingApproval.getApprovalTier())
                .filter(TIER_RANK::contains)
                .max(Comparator.comparingInt(TIER_RANK::indexOf))
                .orElse(null);
    }
}
