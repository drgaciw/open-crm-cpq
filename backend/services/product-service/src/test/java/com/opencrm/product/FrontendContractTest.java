package com.opencrm.product;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;
import com.opencrm.product.bundle.ProductBundleDto;
import java.util.List;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        FrontendContracts.verify("product-service",
                ProductBundleDto.builder().id(6L).productId(9L).items(List.of()).build());
    }
}
