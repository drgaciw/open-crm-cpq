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
import java.util.regex.Pattern;

/**
 * Quote-service BFF for amendment approvals (ADR-013). The browser talks only to quote-service.
 * approval-routing is called with quote-service's own token. The approver is the verified user on this
 * request, not a field from the body.
 */
@Service
@RequiredArgsConstructor
public class AmendmentApprovalBff {

    static final String INVALID_REQUEST_CODE = "INVALID_AMENDMENT_APPROVAL_REQUEST";
    private static final Pattern QUOTE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern POSITIVE_NUMERIC_ID = Pattern.compile("^[1-9][0-9]{0,18}$");

    private final QuoteRepository quotes;
    private final ApprovalRoutingClient routing;
    private final CurrentActor currentActor;

    /**
     * DRG-1035: enforces the shared {@code ^[A-Za-z0-9_-]{1,64}$} quoteId pattern and positive numeric
     * quote identity before any DB query or downstream {@code approval-routing} call.
     */
    public static Long parseValidQuoteId(String rawQuoteId) {
        if (rawQuoteId == null
                || !QUOTE_ID_PATTERN.matcher(rawQuoteId).matches()
                || !POSITIVE_NUMERIC_ID.matcher(rawQuoteId).matches()) {
            throw invalidQuoteId();
        }
        try {
            long parsed = Long.parseLong(rawQuoteId);
            if (parsed <= 0L) {
                throw invalidQuoteId();
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw invalidQuoteId();
        }
    }

    static void requirePositiveQuoteId(Long quoteId) {
        if (quoteId == null || quoteId <= 0L) {
            throw invalidQuoteId();
        }
    }

    /** DRG-1006: a non-positive approval id is refused before the quote read and the approval-routing list call. */
    static void requirePositiveApprovalId(Long approvalId) {
        if (approvalId == null || approvalId <= 0L) {
            throw new BusinessException("approvalId must be a positive numeric identifier",
                    HttpStatus.BAD_REQUEST, INVALID_REQUEST_CODE);
        }
    }

    private static BusinessException invalidQuoteId() {
        return new BusinessException(
                "quoteId must be a positive numeric identifier matching ^[A-Za-z0-9_-]{1,64}$",
                HttpStatus.BAD_REQUEST,
                INVALID_REQUEST_CODE);
    }

    public List<AmendmentRoutingView> list(Long quoteId) {
        requirePositiveQuoteId(quoteId);
        Quote quote = QuoteVisibility.requireVisible(quotes, quoteId);
        String id = String.valueOf(quote.getId());
        return routing.listAmendmentApprovals(id).stream()
                .filter(row -> id.equals(row.getQuoteId()))
                .filter(row -> "CONTRACT_MODIFICATION".equals(row.getApprovalType()))
                .toList();
    }

    public AmendmentRoutingView approve(Long quoteId, Long approvalId, String comment) {
        requirePositiveQuoteId(quoteId);
        requirePositiveApprovalId(approvalId);
        AmendmentRoutingView row = requireRow(quoteId, approvalId);
        requireMayDecide(row.getApprovalTier());
        return routing.approveAmendment(approvalId, comment, actingUserId());
    }

    public AmendmentRoutingView reject(Long quoteId, Long approvalId, String reason, String comment) {
        requirePositiveQuoteId(quoteId);
        requirePositiveApprovalId(approvalId);
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("reason is required",
                    HttpStatus.BAD_REQUEST, INVALID_REQUEST_CODE);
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
        Set<String> authorities = SecurityUtils.getCurrentCaller().map(caller -> caller.authorities()).orElse(Set.of());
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
