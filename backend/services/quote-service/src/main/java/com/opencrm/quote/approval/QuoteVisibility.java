package com.opencrm.quote.approval;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;

import java.util.Optional;

/**
 * The quote lookup scoped by the verified token's tenant ({@code tid}) and account ({@code account_id}), for
 * readers outside this package (DRG-312 evidence chain). Same rule as {@code ApprovalService.requireQuote}, built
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
        if (own.isPresent()
                && (scope.accountId() == null || scope.accountId().equals(own.get().getCustomerExternalId()))) {
            return own.get();
        }
        throw new ResourceNotFoundException("Quote", id);
    }
}
