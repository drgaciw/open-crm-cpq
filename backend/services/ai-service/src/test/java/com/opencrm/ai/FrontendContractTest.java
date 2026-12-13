package com.opencrm.ai;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        FrontendContracts.verify("ai-service");
    }
}
