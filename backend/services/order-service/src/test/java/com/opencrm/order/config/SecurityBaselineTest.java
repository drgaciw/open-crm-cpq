package com.opencrm.order.config;

import com.opencrm.security.test.AbstractSecurityBaselineTest;
import org.junit.jupiter.api.DisplayName;

/**
 * DRG-994 AC-3: the {@code libs/security} baseline chain with this service's own {@code application.yml}, outside the
 * {@code dev} profile, with real signed tokens. Health is public, an anonymous call to the API gets 401, and
 * {@code /internal/**} needs {@code Internal.Invoke}. Access is by role only (ADR-016).
 */
@DisplayName("order-service: ADR-016 baseline chain outside dev")
class SecurityBaselineTest extends AbstractSecurityBaselineTest {

    @Override
    protected String userApiPath() {
        return "/api/v1/orders";
    }
}
