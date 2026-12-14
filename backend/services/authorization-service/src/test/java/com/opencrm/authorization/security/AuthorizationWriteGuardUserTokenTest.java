package com.opencrm.authorization.security;

import com.opencrm.authorization.controller.AuthorizationController;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.TestPropertySource;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DRG-965 follow-ups: the guard is by {@code azp} alone, and {@code authorize} is the only route that opts out.
 */
@Tag("unit")
@TestPropertySource(properties = "opencrm.authorization.administrators.client-ids=" + TestTokens.USER_CLIENT_ID)
@DisplayName("authorization-service writes: user token with an allowlisted azp, and opt-outs")
class AuthorizationWriteGuardUserTokenTest extends AuthorizationWriteGuardTestSupport {

    /**
     * Documents current behaviour, not a wish: a delegated user token whose {@code azp} is allowlisted and that
     * carries {@code Internal.Invoke} passes. Safety rests on Internal.Invoke being an application-only role in Entra
     * (so a user token cannot carry it) and on never allowlisting the gateway's client id. Not verified against Entra.
     */
    @Test
    @DisplayName("a user token with an allowlisted azp and Internal.Invoke passes (documented); without Internal.Invoke it is 403")
    void userTokenWithAllowlistedAzp() throws Exception {
        for (Route route : writeRoutes()) {
            int withRole = call(route, TestTokens.user("alice", "Internal.Invoke").bearer());
            assertTrue(withRole >= 200 && withRole < 300, "user+Internal.Invoke on " + route + " was " + withRole);
            org.junit.jupiter.api.Assertions.assertEquals(403, call(route, TestTokens.user("alice", "Admin").bearer()),
                    "allowlisted azp without Internal.Invoke on " + route);
        }
    }

    @Test
    @DisplayName("authorize is the only controller method that opts out of the administrator guard")
    void onlyAuthorizeOptsOut() {
        var optedOut = Arrays.stream(AuthorizationController.class.getDeclaredMethods())
                .filter(m -> isPermitAll(m))
                .map(item -> item.getName())
                .toList();
        assertThat(optedOut).containsExactly("authorize");
        var classGuard = AuthorizationController.class.getAnnotation(PreAuthorize.class);
        assertThat(classGuard).isNotNull();
        assertThat(classGuard.value()).contains("authorizationAdministrators");
    }

    private static boolean isPermitAll(Method method) {
        PreAuthorize annotation = method.getAnnotation(PreAuthorize.class);
        return annotation != null && !annotation.value().contains("authorizationAdministrators");
    }
}
