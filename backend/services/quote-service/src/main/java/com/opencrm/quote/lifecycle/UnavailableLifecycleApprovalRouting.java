package com.opencrm.quote.lifecycle;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * Fail-closed fallback for {@link LifecycleApprovalRouting} when {@code ApprovalRoutingClient} is
 * not wired. The production BFF binding is {@link BffLifecycleApprovalRouting}.
 */
public class UnavailableLifecycleApprovalRouting implements LifecycleApprovalRouting {

    static final String ERROR_CODE = "LIFECYCLE_APPROVAL_ROUTING_UNAVAILABLE";

    @Override
    public void submit(LifecycleChange change) {
        throw new BusinessException(
                "Lifecycle approval routing is unavailable",
                HttpStatus.SERVICE_UNAVAILABLE,
                ERROR_CODE);
    }
}