package com.opencrm.crm.deal;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.crm.deal.WinLossForecastDtos.PipelineForecastResponse;
import com.opencrm.crm.deal.WinLossForecastDtos.WinLossSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * DRG-503 (BC-17-04) read-only REST endpoints for win/loss correlation and weighted pipeline forecasting.
 */
@RestController
@RequestMapping(WinLossForecastController.BASE_PATH)
@RequiredArgsConstructor
@Tag(name = "Deal Analytics", description = "Base-currency win/loss correlation and weighted pipeline forecasting (ADR-032)")
public class WinLossForecastController {

    public static final String BASE_PATH = "/api/v1/deals/analytics";

    private final WinLossForecastService service;

    @GetMapping("/win-loss")
    @Operation(summary = "Win/loss correlation summary",
            description = "Analyzes closed opportunities by segment, deal type, amount band, owner, and loss reason in base currency (ADR-032).")
    public ApiResponse<WinLossSummaryResponse> getWinLossSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(service.analyzeWinLoss(from, to));
    }

    @GetMapping("/forecast")
    @Operation(summary = "Weighted pipeline forecast",
            description = "Forecasts open opportunities using frozen ADR-032 base amounts, stage probabilities, and historical win-rate calibration.")
    public ApiResponse<PipelineForecastResponse> getPipelineForecast(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetCloseBefore) {
        return ApiResponse.success(service.forecastPipeline(targetCloseBefore));
    }
}
