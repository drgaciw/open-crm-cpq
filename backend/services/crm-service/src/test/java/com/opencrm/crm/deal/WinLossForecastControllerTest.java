package com.opencrm.crm.deal;

import com.opencrm.crm.config.GlobalExceptionHandler;
import com.opencrm.crm.deal.WinLossForecastDtos.PipelineForecastResponse;
import com.opencrm.crm.deal.WinLossForecastDtos.WinLossSummaryResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@DisplayName("DRG-503 (BC-17-04): WinLossForecastController REST endpoints")
class WinLossForecastControllerTest {

    private WinLossForecastService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(WinLossForecastService.class);
        mvc = MockMvcBuilders.standaloneSetup(new WinLossForecastController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("GET /api/v1/deals/analytics/win-loss forwards ISO dates and returns ApiResponse payload")
    void getWinLossSummaryForwardsDatesAndReturnsEnvelope() throws Exception {
        WinLossSummaryResponse payload = new WinLossSummaryResponse(
                "tenant-1", "USD", 4, 3, 1,
                new BigDecimal("0.7500"), new BigDecimal("68000.00"), new BigDecimal("25000.00"),
                1, new BigDecimal("16.67"), new BigDecimal("20.00"),
                List.of(), List.of(), List.of(), List.of(), List.of());
        when(service.analyzeWinLoss(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31)))
                .thenReturn(payload);

        mvc.perform(get("/api/v1/deals/analytics/win-loss")
                        .param("from", "2026-10-01")
                        .param("to", "2026-10-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.baseCurrency").value("USD"))
                .andExpect(jsonPath("$.data.overallWinRate").value(0.75))
                .andExpect(jsonPath("$.data.unconvertedClosedCount").value(1));

        verify(service).analyzeWinLoss(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));
    }

    @Test
    @DisplayName("GET /api/v1/deals/analytics/forecast forwards targetCloseBefore and returns ApiResponse payload")
    void getPipelineForecastForwardsTargetCloseBefore() throws Exception {
        PipelineForecastResponse payload = new PipelineForecastResponse(
                "tenant-1", "USD", 3, 1,
                new BigDecimal("150000.00"), new BigDecimal("100000.00"),
                new BigDecimal("110000.00"), new BigDecimal("0.8000"),
                List.of(), Instant.parse("2026-12-11T12:00:00Z"));
        when(service.forecastPipeline(LocalDate.of(2026, 12, 31))).thenReturn(payload);

        mvc.perform(get("/api/v1/deals/analytics/forecast")
                        .param("targetCloseBefore", "2026-12-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.openDealCount").value(3))
                .andExpect(jsonPath("$.data.unconvertedOpenCount").value(1))
                .andExpect(jsonPath("$.data.weightedForecastBaseAmount").value(100000.0));

        verify(service).forecastPipeline(LocalDate.of(2026, 12, 31));
    }
}
