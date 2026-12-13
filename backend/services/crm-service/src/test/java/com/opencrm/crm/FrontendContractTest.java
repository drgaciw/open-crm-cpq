package com.opencrm.crm;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;
import com.opencrm.crm.deal.DealDto;
import com.opencrm.crm.deal.DealStage;
import com.opencrm.crm.lead.LeadDto;
import com.opencrm.crm.lead.LeadStatus;
import com.opencrm.crm.organization.OrganizationDto;
import java.time.Instant;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        FrontendContracts.verify("crm-service",
                LeadDto.builder().id(2L).status(LeadStatus.QUALIFIED).qualifiedAt(Instant.EPOCH).build(),
                DealDto.builder().id(3L).stage(DealStage.QUALIFICATION).organizationId(7L).build(),
                OrganizationDto.builder().id(7L).name("Synthetic").parentOrganizationId(5L).build());
    }
}
