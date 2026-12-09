package com.opencrm.quote.lifecycle;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Fail-closed production binding for {@link LifecycleApprovalRouting}.
 *
 * <p>DRG-443's matrix routes quote-policy breaches for a quote id, while a lifecycle change has
 * neither a continuation quote id (OQ-560-5) nor lifecycle routing facts. Creating a row with a
 * fabricated quote id, or choosing a tier locally, would bypass the matrix and the ADR-013 BFF
 * contract. Until those inputs exist, submit is refused and the change stays {@code PRICED}.</p>
 */
@Component
public class UnavailableLifecycleApprovalRouting implements LifecycleApprovalRouting {

    static final String ERROR_CODE = "LIFECYCLE_APPROVAL_ROUTING_UNAVAILABLE";

    @Override
    public void submit(LifecycleChange change) {
        throw new BusinessException(
                "Lifecycle approval routing is unavailable: the continuation quote id (OQ-560-5) "
                        + "and lifecycle matrix routing facts are unresolved",
                HttpStatus.SERVICE_UNAVAILABLE,
                ERROR_CODE);
    }
}