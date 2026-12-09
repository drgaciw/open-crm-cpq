package com.opencrm.quote.approval.recovery;

import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.quote.*;
import com.opencrm.quote.ramp.RampPricingSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Applies a canonical terminal decision only to its unchanged pending projection. */
@Service
@RequiredArgsConstructor
public class ApprovalProjectionWriter {
    private static final List<String> TIER_RANK = List.of("DEAL_DESK", "SALES_VP", "CFO");
    private final QuoteRepository quotes;

    public enum Outcome { APPLIED, PENDING, ALREADY_FINAL, CANONICAL_MISMATCH, UNSUPPORTED_STATUS, QUOTE_MISSING, STALE_BINDING }

    @Transactional
    public Outcome reconcile(Long quoteId, Long observedVersion, Long submissionId, RoutingApprovalDto canonical) {
        if (canonical == null || !Objects.equals(submissionId, canonical.getId())
                || !String.valueOf(quoteId).equals(canonical.getQuoteId())) return Outcome.CANONICAL_MISMATCH;
        if ("PENDING".equals(canonical.getStatus())) return Outcome.PENDING;
        if (!"APPROVED".equals(canonical.getStatus()) && !"REJECTED".equals(canonical.getStatus())) return Outcome.UNSUPPORTED_STATUS;
        Quote quote = quotes.findByIdAndDeletedFalse(quoteId).orElse(null);
        if (quote == null) return Outcome.QUOTE_MISSING;
        if (quote.getStatus() != QuoteStatus.PENDING_APPROVAL) return Outcome.ALREADY_FINAL;
        if (!Objects.equals(observedVersion, quote.getVersion())
                || !Objects.equals(submissionId, quote.getApprovalSubmissionId())
                || quote.getApprovalSubmissionVersion() == null || quote.getVersion() == null
                || quote.getVersion() != quote.getApprovalSubmissionVersion() + 1
                || !tierMatchesOrEscalated(quote.getApprovalTier(), canonical)
                || quote.isRampScheduleStale() || RampPricingSnapshot.fingerprint(quote) != null) return Outcome.STALE_BINDING;
        if (canonical.getApprovalTier() != null && !canonical.getApprovalTier().isBlank()) {
            quote.setApprovalTier(canonical.getApprovalTier().trim().toUpperCase(Locale.ROOT));
        }
        if ("REJECTED".equals(canonical.getStatus())) {
            quote.setStatus(QuoteStatus.DRAFT);
            quote.setApprovalState(ApprovalState.REJECTED);
        } else {
            quote.setStatus(QuoteStatus.APPROVED);
            quote.setApprovalState(ApprovalState.APPROVED);
        }
        // JPA @Version fences a concurrent mutation after the checks above, including another worker.
        quotes.saveAndFlush(quote);
        return Outcome.APPLIED;
    }

    private static boolean tierMatchesOrEscalated(String quoteTier, RoutingApprovalDto canonical) {
        if (Objects.equals(quoteTier, canonical.getApprovalTier())) {
            return true;
        }
        if (quoteTier == null || canonical.getApprovalTier() == null) {
            return false;
        }
        String escalatedFrom = canonical.getEscalatedFromTier();
        if (escalatedFrom == null || escalatedFrom.isBlank()) {
            return false;
        }
        String current = quoteTier.trim().toUpperCase(Locale.ROOT);
        String target = canonical.getApprovalTier().trim().toUpperCase(Locale.ROOT);
        int currentRank = TIER_RANK.indexOf(current);
        int targetRank = TIER_RANK.indexOf(target);
        if (currentRank < 0 || targetRank <= currentRank) {
            return false;
        }
        if (current.equals(escalatedFrom.trim().toUpperCase(Locale.ROOT))) {
            return true;
        }
        String path = canonical.getEscalationPath();
        if (path == null || path.isBlank()) {
            return false;
        }
        List<String> steps = java.util.Arrays.stream(path.split("->"))
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .toList();
        int fromIdx = steps.indexOf(current);
        int toIdx = steps.indexOf(target);
        return fromIdx >= 0 && toIdx > fromIdx;
    }
}
