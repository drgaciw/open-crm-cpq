package com.opencrm.contract;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;
import com.opencrm.contract.asset.AssetDto;
import com.opencrm.contract.asset.AssetStatus;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        FrontendContracts.verify("contract-asset-management",
                AssetDto.builder().id(1L).accountId("org-1").status(AssetStatus.ACTIVE).build());
    }
}
