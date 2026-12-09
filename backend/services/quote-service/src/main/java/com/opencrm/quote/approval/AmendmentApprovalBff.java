package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.AmendmentRoutingView;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Quote-service BFF for amendment approvals (ADR-013). The browser talks only to quote-service.
 * approval-routing is called with quote-service's own token. The approver is the verified user on this
 * request, not a field from the body.
 */
@Service
@RequiredArgsConstructor
public class AmendmentApprovalBff {

    private final QuoteRepository quotes;
    private final ApprovalRoutingClient routing;
    private final CurrentActor currentActor;

    public List<AmendmentRoutingView> list(Long quoteId) {
        Quote quote = QuoteVisibility.requireVisible(quotes, quoteId);
        String id = String.valueOf(quote.getId());
        return routing.listAmendmentApprovals(id).stream()
                .filter(row -> id.equals(row.getQuoteId()))
                .filter(row -> "CONTRACT_MODIFICATION".equals(row.getApprovalType()))
                .toList();
    }

    public AmendmentRoutingView approve(Long quoteId, Long approvalId, String comment) {
        AmendmentRoutingView row = requireRow(quoteId, approvalId);
        requireMayDecide(row.getApprovalTier());
        return routing.approveAmendment(approvalId, comment, actingUserId());
    }

    public AmendmentRoutingView reject(Long quoteId, Long approvalId, String reason, String comment) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("rejectionReason is required",
                    HttpStatus.BAD_REQUEST, "INVALID_AMENDMENT_APPROVAL_REQUEST");
        }
        AmendmentRoutingView row = requireRow(quoteId, approvalId);
        requireMayDecide(row.getApprovalTier());
        return routing.rejectAmendment(approvalId, reason, comment, actingUserId());
    }

    private AmendmentRoutingView requireRow(Long quoteId, Long approvalId) {
        return list(quoteId).stream()
                .filter(row -> approvalId.equals(row.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalRequest", approvalId));
    }

    private static void requireMayDecide(String tier) {
        Set<String> authorities = SecurityUtils.getCurrentCaller().map(Caller::authorities).orElse(Set.of());
        if (!mayDecide(authorities, tier)) {
            throw new BusinessException("Caller lacks authority to decide tier " + tier,
                    HttpStatus.FORBIDDEN, "INSUFFICIENT_APPROVAL_TIER");
        }
    }

    static boolean mayDecide(Set<String> authorities, String tier) {
        if (tier == null || authorities == null) {
            return false;
        }
        boolean desk = authorities.contains(EntraRoleAuthorities.authorityFor("DealDesk"));
        boolean vp = authorities.contains(EntraRoleAuthorities.authorityFor("SalesVP"));
        boolean cfo = authorities.contains(EntraRoleAuthorities.authorityFor("CFO"));
        return switch (tier.trim().toUpperCase(Locale.ROOT)) {
            case "DEAL_DESK" -> desk || vp || cfo;
            case "SALES_VP" -> vp || cfo;
            case "CFO" -> cfo;
            default -> false;
        };
    }

    private String actingUserId() {
        Caller caller = SecurityUtils.getCurrentCaller().orElse(null);
        if (caller instanceof Caller.User user) {
            return user.actorId();
        }
        if (caller == null && currentActor.unverifiedCallersAllowed()) {
            return currentActor.id();
        }
        throw new BusinessException("Only a verified human approver may decide an amendment approval",
                HttpStatus.FORBIDDEN, "ACTOR_REQUIRED");
    }
}
