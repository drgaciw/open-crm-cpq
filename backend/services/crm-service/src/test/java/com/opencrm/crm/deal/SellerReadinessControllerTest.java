package com.opencrm.crm.deal;

import com.opencrm.crm.config.GlobalExceptionHandler;
import com.opencrm.crm.deal.SellerReadinessDtos.ContributingFact;
import com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessAssessment;
import com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@DisplayName("DRG-503 (A5.1 / A5.2): SellerReadinessController REST endpoint")
class SellerReadinessControllerTest {

    private SellerReadinessService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(SellerReadinessService.class);
        mvc = MockMvcBuilders.standaloneSetup(new SellerReadinessController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("GET /api/v1/deals/analytics/readiness returns separate readiness payload with ApiResponse envelope")
    void getSellerReadinessReturnsEnvelope() throws Exception {
        Instant now = Instant.parse("2026-12-12T12:00:00Z");
        ContributingFact fact = new ContributingFact("ACCOUNT_LINKED", "Account linked", 20, now);
        SellerReadinessAssessment assessment = new SellerReadinessAssessment(
                "OPPORTUNITY", 42L, "Acme Renewal", "QUALIFICATION_30D", 55,
                "QUALIFICATION_READINESS", false, true, "OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE",
                false, 3L, List.of(fact),
                List.of("PURCHASE_AUTHORITY_BUYING_ROLE", "ACCEPTED_QUOTE"),
                "Confirm who holds purchase authority (Decision Maker or Economic Buyer) for this opportunity."
        );
        SellerReadinessResponse payload = new SellerReadinessResponse(
                "tenant-1", "OPPORTUNITY", "QUALIFICATION_30D", "QUALIFICATION_READINESS",
                false, true, 55, 3L, List.of(fact),
                assessment.missingItems(), assessment.nextPlaybookQuestion(),
                "OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE", List.of(assessment), now
        );
        when(service.evaluateReadiness(42L, null, "QUALIFICATION_30D")).thenReturn(payload);

        mvc.perform(get("/api/v1/deals/analytics/readiness")
                        .param("dealId", "42")
                        .param("horizon", "QUALIFICATION_30D"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.readinessScore").value(55))
                .andExpect(jsonPath("$.data.readinessLabel").value("QUALIFICATION_READINESS"))
                .andExpect(jsonPath("$.data.calibratedOutcomeModelApproved").value(false))
                .andExpect(jsonPath("$.data.forecastProbabilityUnchanged").value(true))
                .andExpect(jsonPath("$.data.evidenceAgeDays").value(3))
                .andExpect(jsonPath("$.data.missingItems[0]").value("PURCHASE_AUTHORITY_BUYING_ROLE"))
                .andExpect(jsonPath("$.data.closeWonGuard").value("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE"));

        verify(service).evaluateReadiness(42L, null, "QUALIFICATION_30D");
    }
}
