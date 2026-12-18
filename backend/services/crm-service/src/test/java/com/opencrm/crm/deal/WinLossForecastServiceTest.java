package com.opencrm.crm.deal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.deal.WinLossForecastDtos.CorrelationBucket;
import com.opencrm.crm.deal.WinLossForecastDtos.LossReasonBucket;
import com.opencrm.crm.deal.WinLossForecastDtos.PipelineForecastResponse;
import com.opencrm.crm.deal.WinLossForecastDtos.StageForecastBucket;
import com.opencrm.crm.deal.WinLossForecastDtos.WinLossSummaryResponse;
import com.opencrm.crm.organization.Organization;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-503 (BC-17-04): WinLossForecastService ADR-032 base-currency correlation & forecasting")
class WinLossForecastServiceTest {

    private static final String TENANT = "11111111-1111-4111-8111-111111111111";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-11T12:00:00Z"), ZoneOffset.UTC);

    private DealRepository dealRepository;
    private DealCurrencyConverter currencyConverter;
    private WinLossForecastService service;

    @BeforeEach
    void setUp() {
        dealRepository = mock(DealRepository.class);
        currencyConverter = mock(DealCurrencyConverter.class);
        when(currencyConverter.baseCurrency()).thenReturn("USD");
        service = new WinLossForecastService(dealRepository, currencyConverter, FIXED_CLOCK);
        signIn(TENANT);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Win/loss computes win rate, cycle days, correlation buckets, and excludes unconverted mixed-currency deals (ADR-032)")
    void winLossComputesBucketsCycleTimesAndHonorsAdr032BaseAmountOnly() {
        Organization finTech = Organization.builder().name("FinCorp").industry("FinTech").build();
        Organization manufacturing = Organization.builder().name("SteelCo").industry("Manufacturing").build();

        // 1. Won SMALL ($8,000 USD), 10-day cycle
        Deal wonSmall = deal(DealStage.WON, DealType.NEW_BUSINESS, finTech, "owner-1",
                new BigDecimal("8000.00"), "USD", new BigDecimal("8000.00"), "USD",
                Instant.parse("2026-10-01T00:00:00Z"), LocalDate.of(2026, 10, 11), null, null, null);

        // 2. Won ENTERPRISE ($60,000 USD converted from EUR 55,000), 30-day cycle
        Deal wonEnterprise = deal(DealStage.WON, DealType.RENEWAL, manufacturing, "owner-1",
                new BigDecimal("55000.00"), "EUR", new BigDecimal("60000.00"), "USD",
                Instant.parse("2026-10-01T00:00:00Z"), LocalDate.of(2026, 10, 31), null, null, null);

        // 3. Lost MID ($25,000 USD), 20-day cycle, lost reason "Price"
        Deal lostMid = deal(DealStage.LOST, DealType.NEW_BUSINESS, finTech, "owner-2",
                new BigDecimal("25000.00"), "USD", new BigDecimal("25000.00"), "USD",
                Instant.parse("2026-10-05T00:00:00Z"), LocalDate.of(2026, 10, 25), "Price", null, null);

        // 4. Won UNCONVERTED (EUR 100,000 with baseAmount = null -> MUST NOT be added 1:1 to USD totals!)
        Deal wonUnconvertedEur = deal(DealStage.WON, DealType.UPSELL, finTech, null,
                new BigDecimal("100000.00"), "EUR", null, null,
                Instant.parse("2026-10-10T00:00:00Z"), LocalDate.of(2026, 10, 20), null, null, null);

        // 5. Open deal (must be ignored by win/loss summary)
        Deal openDeal = deal(DealStage.PROPOSAL, DealType.NEW_BUSINESS, finTech, "owner-1",
                new BigDecimal("40000.00"), "USD", new BigDecimal("40000.00"), "USD",
                Instant.parse("2026-10-15T00:00:00Z"), null, null, 60, LocalDate.of(2026, 12, 20));

        // 6. Soft-deleted/archived closed deal (defensively ignored even if returned)
        Deal deletedWon = deal(DealStage.WON, DealType.NEW_BUSINESS, finTech, "owner-1",
                new BigDecimal("999999.00"), "USD", new BigDecimal("999999.00"), "USD",
                Instant.parse("2026-10-01T00:00:00Z"), LocalDate.of(2026, 10, 5), null, null, null);
        deletedWon.setDeleted(true);

        when(dealRepository.findAllByDeletedFalse())
                .thenReturn(List.of(wonSmall, wonEnterprise, lostMid, wonUnconvertedEur, openDeal, deletedWon));

        WinLossSummaryResponse summary = service.analyzeWinLoss(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));

        assertThat(summary.tenantId()).isEqualTo(TENANT);
        assertThat(summary.baseCurrency()).isEqualTo("USD");
        assertThat(summary.totalClosedDeals()).isEqualTo(4);
        assertThat(summary.wonCount()).isEqualTo(3);
        assertThat(summary.lostCount()).isEqualTo(1);
        assertThat(summary.overallWinRate()).isEqualByComparingTo("0.7500");
        // ADR-032 proof: 8,000 + 60,000 = 68,000.00 (EUR 100,000 with null baseAmount NEVER added 1:1!)
        assertThat(summary.wonBaseAmount()).isEqualByComparingTo("68000.00");
        assertThat(summary.lostBaseAmount()).isEqualByComparingTo("25000.00");
        assertThat(summary.unconvertedClosedCount()).isEqualTo(1);
        // Win cycle days: (10 + 30 + 10) / 3 = 16.67; loss cycle days: 20.00
        assertThat(summary.averageWinCycleDays()).isEqualByComparingTo("16.67");
        assertThat(summary.averageLossCycleDays()).isEqualByComparingTo("20.00");

        assertThat(summary.byAmountBand()).extracting(correlationBucket -> correlationBucket.dimensionValue())
                .containsExactly("SMALL", "MID", "ENTERPRISE", "UNCONVERTED");
        CorrelationBucket unconvertedBand = summary.byAmountBand().get(3);
        assertThat(unconvertedBand.wonCount()).isEqualTo(1);
        assertThat(unconvertedBand.wonBaseAmount()).isEqualByComparingTo("0.00");
        assertThat(unconvertedBand.unconvertedCount()).isEqualTo(1);

        assertThat(summary.byOwner()).extracting(correlationBucket -> correlationBucket.dimensionValue())
                .containsExactly("owner-1", "owner-2", "unassigned");
        assertThat(summary.bySegment()).extracting(correlationBucket -> correlationBucket.dimensionValue())
                .containsExactly("FinTech", "Manufacturing");
        assertThat(summary.byLossReason()).containsExactly(
                new LossReasonBucket("Price", 1, new BigDecimal("25000.00"), 0));
    }

    @Test
    @DisplayName("Empty dataset returns zero rates and amounts safely with no divide-by-zero")
    void emptyDatasetReturnsSafeZeros() {
        when(dealRepository.findAllByDeletedFalse()).thenReturn(List.of());

        WinLossSummaryResponse summary = service.analyzeWinLoss(null, null);
        assertThat(summary.totalClosedDeals()).isZero();
        assertThat(summary.overallWinRate()).isEqualByComparingTo("0.0000");
        assertThat(summary.wonBaseAmount()).isEqualByComparingTo("0.00");
        assertThat(summary.lostBaseAmount()).isEqualByComparingTo("0.00");
        assertThat(summary.averageWinCycleDays()).isEqualByComparingTo("0.00");
        assertThat(summary.averageLossCycleDays()).isEqualByComparingTo("0.00");
        assertThat(summary.unconvertedClosedCount()).isZero();

        PipelineForecastResponse forecast = service.forecastPipeline(null);
        assertThat(forecast.openDealCount()).isZero();
        assertThat(forecast.unconvertedOpenCount()).isZero();
        assertThat(forecast.unweightedPipelineBaseAmount()).isEqualByComparingTo("0.00");
        assertThat(forecast.weightedForecastBaseAmount()).isEqualByComparingTo("0.00");
        assertThat(forecast.historicalAdjustedForecastBaseAmount()).isEqualByComparingTo("0.00");
        assertThat(forecast.historicalWinRateApplied()).isNull();
        assertThat(forecast.byStage()).hasSize(5);
    }

    @Test
    @DisplayName("Forecast weights converted base amounts, tracks unconverted open deals, and calibrates when >= 5 closed deals exist")
    void forecastWeightsBaseAmountsExcludesUnconvertedAndAppliesHistoricalCalibration() {
        // 5 historical closed deals: 4 WON, 1 LOST -> empirical win rate = 0.8000
        List<Deal> deals = List.of(
                closedSimple(DealStage.WON),
                closedSimple(DealStage.WON),
                closedSimple(DealStage.WON),
                closedSimple(DealStage.WON),
                closedSimple(DealStage.LOST),
                // Open PROPOSAL ($100,000 USD, probability null -> canonical 60% => weighted 60,000.00;
                // historical calibrated (0.60 + 0.80)/2 = 0.70 => 70,000.00)
                deal(DealStage.PROPOSAL, DealType.NEW_BUSINESS, null, "owner-1",
                        new BigDecimal("100000.00"), "USD", new BigDecimal("100000.00"), "USD",
                        Instant.parse("2026-11-01T00:00:00Z"), null, null, null, LocalDate.of(2026, 12, 20)),
                // Open NEGOTIATION ($50,000 USD, explicit prob 80% => weighted 40,000.00;
                // historical calibrated (0.80 + 0.80)/2 = 0.80 => 40,000.00)
                deal(DealStage.NEGOTIATION, DealType.UPSELL, null, "owner-1",
                        new BigDecimal("50000.00"), "USD", new BigDecimal("50000.00"), "USD",
                        Instant.parse("2026-11-01T00:00:00Z"), null, null, 80, LocalDate.of(2026, 12, 28)),
                // Open UNCONVERTED JPY 5,000,000 (baseAmount null -> excluded from USD totals, counted in unconvertedOpenCount!)
                deal(DealStage.NEGOTIATION, DealType.NEW_BUSINESS, null, "owner-2",
                        new BigDecimal("5000000"), "JPY", null, null,
                        Instant.parse("2026-11-05T00:00:00Z"), null, null, 80, LocalDate.of(2026, 12, 29)),
                // Open deal closing AFTER targetCloseBefore (excluded by date filter)
                deal(DealStage.PROSPECTING, DealType.NEW_BUSINESS, null, "owner-2",
                        new BigDecimal("200000.00"), "USD", new BigDecimal("200000.00"), "USD",
                        Instant.parse("2026-11-05T00:00:00Z"), null, null, 10, LocalDate.of(2027, 2, 1))
        );
        when(dealRepository.findAllByDeletedFalse()).thenReturn(deals);

        PipelineForecastResponse forecast = service.forecastPipeline(LocalDate.of(2026, 12, 31));

        assertThat(forecast.tenantId()).isEqualTo(TENANT);
        assertThat(forecast.baseCurrency()).isEqualTo("USD");
        assertThat(forecast.openDealCount()).isEqualTo(3);
        assertThat(forecast.unconvertedOpenCount()).isEqualTo(1);
        assertThat(forecast.unweightedPipelineBaseAmount()).isEqualByComparingTo("150000.00");
        assertThat(forecast.weightedForecastBaseAmount()).isEqualByComparingTo("100000.00");
        assertThat(forecast.historicalWinRateApplied()).isEqualByComparingTo("0.8000");
        assertThat(forecast.historicalAdjustedForecastBaseAmount()).isEqualByComparingTo("110000.00");
        assertThat(forecast.generatedAt()).isEqualTo(FIXED_CLOCK.instant());

        StageForecastBucket negotiation = forecast.byStage().stream()
                .filter(b -> b.stage() == DealStage.NEGOTIATION).findFirst().orElseThrow();
        assertThat(negotiation.dealCount()).isEqualTo(2);
        assertThat(negotiation.unconvertedCount()).isEqualTo(1);
        assertThat(negotiation.unweightedBaseAmount()).isEqualByComparingTo("50000.00");
        assertThat(negotiation.weightedBaseAmount()).isEqualByComparingTo("40000.00");
    }

    @Test
    @DisplayName("Requires verified authenticated user + tenant claim and rejects inverted date windows")
    void enforcesAuthTenantAndDateRangeValidation() {
        assertThatThrownBy(() -> service.analyzeWinLoss(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(WinLossForecastService.INVALID_DATE_RANGE);
                });

        signIn(null);
        assertThatThrownBy(() -> service.forecastPipeline(null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(WinLossForecastService.TENANT_REQUIRED);
                });

        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> service.analyzeWinLoss(null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(ex.getErrorCode()).isEqualTo(WinLossForecastService.AUTHENTICATION_REQUIRED);
                });
    }

    private static Deal closedSimple(DealStage stage) {
        return deal(stage, DealType.NEW_BUSINESS, null, "owner-hist",
                new BigDecimal("10000.00"), "USD", new BigDecimal("10000.00"), "USD",
                Instant.parse("2026-09-01T00:00:00Z"), LocalDate.of(2026, 9, 15),
                stage == DealStage.LOST ? "Timing" : null, null, null);
    }

    private static Deal deal(
            DealStage stage, DealType type, Organization org, String ownerId,
            BigDecimal amount, String currency, BigDecimal baseAmount, String baseCurrency,
            Instant createdAt, LocalDate actualCloseDate, String lostReason,
            Integer probability, LocalDate expectedCloseDate) {
        Deal d = Deal.builder()
                .name("Deal-" + stage)
                .stage(stage)
                .type(type)
                .organization(org)
                .ownerId(ownerId)
                .amount(amount)
                .currency(currency)
                .baseAmount(baseAmount)
                .baseCurrency(baseCurrency)
                .actualCloseDate(actualCloseDate)
                .lostReason(lostReason)
                .probability(probability)
                .expectedCloseDate(expectedCloseDate)
                .build();
        d.setCreatedAt(createdAt);
        return d;
    }

    private static void signIn(String tenantId) {
        Jwt.Builder builder = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .issuer(TestTokens.ISSUER)
                .subject("user-oid-1")
                .claim("oid", "user-oid-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        if (tenantId != null) {
            builder.claim("tid", tenantId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(builder.build(), List.of(() -> "ROLE_CPQ_USER")));
    }
}
