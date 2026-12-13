package com.opencrm.approval;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.dto.ApprovalRequestDto;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        FrontendContracts.verify("approval-routing",
                ApprovalRequestDto.builder().id(5L).quoteId("17").status(ApprovalStatus.CANCELLED).build());
    }
}
