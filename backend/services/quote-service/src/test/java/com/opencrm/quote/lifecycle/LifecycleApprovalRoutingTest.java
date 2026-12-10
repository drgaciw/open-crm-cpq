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
    @DisplayName("continuation quote id is not the change id or the contract id")
    void continuationQuoteIdIsNotChangeOrContract() {
        UUID changeId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee");
        UUID contractId = UUID.fromString("6b1c2a10-0c3a-4b7e-9f11-2a6e0c9d4b21");
        LifecycleChange change = new LifecycleChange();
        change.setId(changeId);
        change.setContractId(contractId);

        String quoteId = BffLifecycleApprovalRouting.continuationQuoteId(change);

        assertThat(quoteId).isNotBlank().matches("^[A-Za-z0-9_-]{1,64}$");
        assertThat(quoteId).isNotEqualTo(changeId.toString()).isNotEqualTo(contractId.toString());
    }
}