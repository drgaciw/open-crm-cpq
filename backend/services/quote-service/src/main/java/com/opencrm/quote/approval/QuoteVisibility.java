package com.opencrm.quote.approval;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.Optional;

/**
 * The quote lookup scoped by the verified token's tenant ({@code tid}) and account ({@code account_id}), for
 * callers outside this package. Same rule as {@code ApprovalService.requireQuote}, built
 * on the same {@link ApprovalAccess} scope:
 * <ul>
 *   <li>no JWT (dev permit-all, unit tests): not scoped;</li>
 *   <li>a JWT without {@code tid}: 403 {@code TENANT_REQUIRED} (from {@link ApprovalAccess#current()});</li>
 *   <li>another tenant's quote, another account's quote, and a missing quote: the same 404.</li>
 * </ul>
 * {@code ApprovalService.requireQuote} is left as is (GitNexus impact: HIGH); folding it onto this helper is a
 * separate change.
 */
public final class QuoteVisibility {

    private QuoteVisibility() {
    }

    public static Quote requireVisible(QuoteRepository quoteRepository, Long id) {
        ApprovalAccess.Scope scope = ApprovalAccess.current();
        if (!scope.enforced()) {
            return quoteRepository.findByIdAndDeletedFalse(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Quote", id));
        }
        Optional<Quote> own = quoteRepository.findByIdAndTenantIdAndDeletedFalse(id, scope.tenantId());
        if (own.isPresent() && inAccount(scope, own.get())) {
            return own.get();
        }
        throw new ResourceNotFoundException("Quote", id);
    }

    /** {@link #requireVisible} by quote number: a hidden quote and a missing one give the same 404. */
    public static Quote requireVisibleByNumber(QuoteRepository quoteRepository, String quoteNumber) {
        ApprovalAccess.Scope scope = ApprovalAccess.current();
        return quoteRepository.findByQuoteNumberAndDeletedFalse(quoteNumber)
                .filter(quote -> !scope.enforced()
                        || (scope.tenantId().equals(quote.getTenantId()) && inAccount(scope, quote)))
                .orElseThrow(() -> new ResourceNotFoundException("Quote with number: " + quoteNumber));
    }

    /** {@link #requireVisible} by quote UUID: a hidden quote and a missing one give the same 404. */
    public static Quote requireVisibleByUuid(QuoteRepository quoteRepository, java.util.UUID uuid) {
        ApprovalAccess.Scope scope = ApprovalAccess.current();
        if (uuid == null) {
            throw new ResourceNotFoundException("Quote", "null");
        }
        return quoteRepository.findByUuidAndDeletedFalse(uuid.toString())
                .filter(quote -> !scope.enforced()
                        || (scope.tenantId().equals(quote.getTenantId()) && inAccount(scope, quote)))
                .orElseThrow(() -> new ResourceNotFoundException("Quote", uuid.toString()));
    }

    /** For a read that does not otherwise load the quote: an unscoped call looks nothing up, as before. */
    public static void requireVisibleWhenScoped(QuoteRepository quoteRepository, Long id) {
        if (ApprovalAccess.current().enforced()) {
            requireVisible(quoteRepository, id);
        }
    }

    /** The same rule as a list filter. Matches every row when the caller is not scoped. */
    public static Specification<Quote> visibleToCaller() {
        ApprovalAccess.Scope scope = ApprovalAccess.current();
        return (root, query, cb) -> {
            if (!scope.enforced()) {
                return cb.conjunction();
            }
            Predicate tenant = cb.equal(root.get("tenantId"), scope.tenantId());
            return scope.accountId() == null
                    ? tenant
                    : cb.and(tenant, cb.equal(root.get("customerExternalId"), scope.accountId()));
        };
    }

    private static boolean inAccount(ApprovalAccess.Scope scope, Quote quote) {
        return scope.accountId() == null || scope.accountId().equals(quote.getCustomerExternalId());
    }
}
