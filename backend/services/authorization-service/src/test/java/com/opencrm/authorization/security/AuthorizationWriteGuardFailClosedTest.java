package com.opencrm.authorization.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DRG-965 AC-1/AC-2: no allowlist configured means no administrator. Every {@code Internal.Invoke} caller is refused
 * on the write routes.
 */
@Tag("unit")
@DisplayName("authorization-service writes: empty allowlist fails closed")
class AuthorizationWriteGuardFailClosedTest extends AuthorizationWriteGuardTestSupport {

    @Test
    @DisplayName("with no administrator configured every service token is 403 on every write route")
    void emptyAllowlistRefusesEveryone() throws Exception {
        for (Route route : writeRoutes()) {
            assertEquals(403, call(route, service(ADMIN_CLIENT)), "service on " + route);
            assertEquals(403, call(route, service(OTHER_CLIENT)), "service on " + route);
        }
    }

    @Test
    @DisplayName("the authorize read is unaffected")
    void authorizeRemainsOpenToServices() throws Exception {
        assertEquals(200, authorize(service(OTHER_CLIENT)));
    }
}
