package com.opencrm.authorization.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** DRG-965: dev mode keeps permitting everything, like every other API in dev mode (ADR-016 decision 4). */
@Tag("unit")
@TestPropertySource(properties = "opencrm.security.mode=dev")
@DisplayName("authorization-service writes: dev mode")
class AuthorizationWriteGuardDevModeTest extends AuthorizationWriteGuardTestSupport {

    @Test
    @DisplayName("dev mode permits the write routes without a token")
    void devModePermits() throws Exception {
        for (Route route : writeRoutes()) {
            int status = call(route, null);
            assertTrue(status >= 200 && status < 300, "dev mode on " + route + " was " + status);
        }
    }
}
