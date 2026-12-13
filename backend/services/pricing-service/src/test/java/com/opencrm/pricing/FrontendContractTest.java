package com.opencrm.pricing;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;
import com.opencrm.pricing.waterfall.FinancialMetrics;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import com.opencrm.pricing.execution.PricingAuditEntryDto;
import com.opencrm.common.dto.ApiResponse;
import org.springframework.core.ParameterizedTypeReference;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        // Non-admin view. PricingAuditViews deliberately suppresses cost data for this client.
        var audit = new ParameterizedTypeReference<ApiResponse<List<PricingAuditEntryDto>>>() {};
        FrontendContracts.verifyResponses("pricing-service", Map.of("PricingExecutionController_getAuditTrail", audit.getType()),
                PricingContext.builder().customerExternalId("org-1").pricingDate(LocalDate.of(2026, 1, 1))
                        .lineItems(List.of(PricingLineRequest.builder().productExternalId("seat").quantity(2).build())).build(),
                PricingResult.builder().success(true).financialMetrics(FinancialMetrics.builder()
                        .exitArr(new BigDecimal("2379.00")).marginFraction(new BigDecimal("0.350125"))
                        .marginSource("cost-basis").build()).build());
    }
}
