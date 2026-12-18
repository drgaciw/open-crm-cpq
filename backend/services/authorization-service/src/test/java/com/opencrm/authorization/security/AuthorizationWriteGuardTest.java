package com.opencrm.authorization.security;

import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DRG-965 AC-1: with one administrator client id configured, an {@code Internal.Invoke} caller that is not that
 * client is refused (403) on assign, revoke and grant; the administrator client passes.
 */
@Tag("unit")
@TestPropertySource(properties = "opencrm.authorization.administrators.client-ids=" + AuthorizationWriteGuardTestSupport.ADMIN_CLIENT)
@DisplayName("authorization-service writes: administrator client allowlist")
class AuthorizationWriteGuardTest extends AuthorizationWriteGuardTestSupport {

    @Test
    @DisplayName("write routes are discovered from the handler mapping: assign, revoke and grant")
    void discoversWriteRoutes() {
        assertThat(writeRoutes().stream().map(route -> route.toString())).containsExactlyInAnyOrder(
                "POST /internal/v1/authorization/role-assignments",
                "DELETE /internal/v1/authorization/role-assignments",
                "POST /internal/v1/authorization/permission-grants");
    }

    @Test
    @DisplayName("an Internal.Invoke caller that is not an administrator is 403 on every write route")
    void nonAdministratorServiceIsRefused() throws Exception {
        for (Route route : writeRoutes()) {
            assertEquals(403, call(route, service(OTHER_CLIENT)), "other service on " + route);
            assertEquals(403, call(route, service("quote-service")), "quote-service on " + route);
            assertEquals(403, call(route, service("pricing-service")), "pricing-service on " + route);
        }
    }

    @Test
    @DisplayName("the allowlisted administrator client passes on every write route")
    void administratorPasses() throws Exception {
        for (Route route : writeRoutes()) {
            int status = call(route, service(ADMIN_CLIENT));
            assertTrue(status >= 200 && status < 300, "administrator on " + route + " was " + status);
        }
    }

    @Test
    @DisplayName("user tokens are refused, an Admin user and a user naming the admin client included; anonymous is 401")
    void userTokensAreRefused() throws Exception {
        for (Route route : writeRoutes()) {
            assertEquals(403, call(route, TestTokens.user("alice", "Admin").bearer()), "Admin user on " + route);
            assertEquals(403, call(route, TestTokens.user(ADMIN_CLIENT, "CPQ.User").bearer()), "user on " + route);
            assertEquals(401, call(route, null), "anonymous on " + route);
        }
    }

    @Test
    @DisplayName("an Internal.Invoke token whose azp only resembles an allowlisted id never passes")
    void lookalikeClientIdIsRefused() throws Exception {
        for (Route route : writeRoutes()) {
            assertEquals(403, call(route, service(ADMIN_CLIENT + "0")), "suffix on " + route);
            assertEquals(403, call(route, service(" ")), "blank on " + route);
        }
    }

    @Test
    @DisplayName("the authorize read stays open to any Internal.Invoke caller")
    void authorizeRemainsOpenToServices() throws Exception {
        assertEquals(200, authorize(service(OTHER_CLIENT)));
        assertEquals(200, authorize(service(ADMIN_CLIENT)));
    }
}
