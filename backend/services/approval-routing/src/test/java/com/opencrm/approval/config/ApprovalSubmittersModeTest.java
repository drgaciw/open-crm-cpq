package com.opencrm.approval.config;

import com.opencrm.security.web.OpenCrmSecurityProperties;
import com.opencrm.security.web.OpenCrmSecurityProperties.SecurityMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.TestingAuthenticationToken;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-980: dev mode without a token is a local path only. The submit allowlist takes its mode from the same
 * {@code mode()} guard as the baseline chain and the actor bean, so a production marker with dev mode cannot start.
 */
@Tag("unit")
@DisplayName("approval submitters: dev mode is never a production path")
class ApprovalSubmittersModeTest {

    private static ApprovalSubmitterProperties allowlist(String... ids) {
        ApprovalSubmitterProperties properties = new ApprovalSubmitterProperties();
        properties.setClientIds(List.of(ids));
        return properties;
    }

    private static OpenCrmSecurityProperties mode(SecurityMode mode) {
        OpenCrmSecurityProperties properties = new OpenCrmSecurityProperties();
        properties.setMode(mode);
        return properties;
    }

    @Test
    @DisplayName("dev mode with opencrm.env prod or production refuses to start")
    void devModeInProductionDoesNotStart() {
        for (String marker : new String[]{"prod", "production"}) {
            MockEnvironment environment = new MockEnvironment().withProperty("opencrm.env", marker);
            assertThatThrownBy(() -> new ApprovalSubmitters(allowlist("quote-service"), mode(SecurityMode.DEV), environment))
                    .isInstanceOf(IllegalStateException.class);
        }
        MockEnvironment devProfile = new MockEnvironment().withProperty("opencrm.env", "prod");
        devProfile.setActiveProfiles("dev");
        assertThatThrownBy(() -> new ApprovalSubmitters(allowlist("quote-service"), new OpenCrmSecurityProperties(), devProfile))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("jwt mode with an empty allowlist admits nobody, and an unauthenticated caller is never admitted")
    void jwtModeFailsClosed() {
        ApprovalSubmitters submitters = new ApprovalSubmitters(allowlist(), mode(SecurityMode.JWT), new MockEnvironment());
        assertThat(submitters.permits(null)).isFalse();
        assertThat(submitters.permits(new TestingAuthenticationToken("x", "y", "ROLE_Internal_Invoke"))).isFalse();
    }

    @Test
    @DisplayName("dev mode outside production permits everything, as the rest of the chain does")
    void devModeLocallyIsOpen() {
        ApprovalSubmitters submitters = new ApprovalSubmitters(allowlist(), mode(SecurityMode.DEV), new MockEnvironment());
        assertThat(submitters.permits(null)).isTrue();
    }
}
