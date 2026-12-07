package com.opencrm.contract.asset;

import com.opencrm.security.SecurityUtils;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LocalAssetReadIdentityFilterTest {
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private final LocalAssetReadIdentityFilter filter = new LocalAssetReadIdentityFilter(TENANT, "127.0.0.1", "dev");

    @Test
    void suppliesARequestScopedIdentityForLoopbackAssetReads() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/assets");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertEquals(TENANT, InstalledBaseReadScope.current().tenantId()));
        assertFalse(SecurityUtils.isAuthenticated());
    }

    @Test
    void leavesWritesOtherRoutesAndNonLoopbackRequestsAnonymous() throws Exception {
        var remote = new MockHttpServletRequest("GET", "/api/v1/assets");
        remote.setRemoteAddr("192.0.2.1");
        for (var request : new MockHttpServletRequest[] {
                remote, new MockHttpServletRequest("POST", "/api/v1/assets"),
                new MockHttpServletRequest("GET", "/api/v1/assets-other")
        }) {
            filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                    assertFalse(SecurityUtils.isAuthenticated()));
        }
    }

    @Test
    void refusesToRunWithANonLoopbackBind() {
        assertThrows(IllegalStateException.class, () -> new LocalAssetReadIdentityFilter(TENANT, "0.0.0.0", "dev"));
        assertThrows(IllegalStateException.class, () -> new LocalAssetReadIdentityFilter(TENANT, "127.0.0.1", "jwt"));
    }
}
