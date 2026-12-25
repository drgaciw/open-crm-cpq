package com.opencrm.quote.lifecycle;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRG-936: lifecycle submit must not invent a tier or an approval row while routing is undecided. */
@DisplayName("DRG-936 lifecycle approval routing")
class LifecycleApprovalRoutingTest {

    @Test
    @DisplayName("production binding refuses closed with a stable code and no local tier")
    void productionBindingFailsClosed() {
        LifecycleApprovalRouting routing = new UnavailableLifecycleApprovalRouting();

        assertThatThrownBy(() -> routing.submit(new LifecycleChange()))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> {
                    BusinessException business = (BusinessException) error;
                    assertThat(business.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(business.getErrorCode())
                            .isEqualTo("LIFECYCLE_APPROVAL_ROUTING_UNAVAILABLE");
                });
    }

    @Test
    @DisplayName("an unlinked change never sends a synthetic quote to routing")
    void missingLinkLeavesChangePending() {
        var client = org.mockito.Mockito.mock(com.opencrm.quote.client.ApprovalRoutingClient.class);
        var db = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var change = new LifecycleChange();
        change.setId(UUID.randomUUID());
        change.setTid("tenant-a");
        change.setVersion(2L);
        assertThatThrownBy(() -> new BffLifecycleApprovalRouting(client, db).submit(change))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("CONTINUATION_QUOTE_REQUIRED");
                });
        org.mockito.Mockito.verifyNoInteractions(client);
    }
}