package com.opencrm.authorization;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        FrontendContracts.verify("authorization-service");
    }
}
