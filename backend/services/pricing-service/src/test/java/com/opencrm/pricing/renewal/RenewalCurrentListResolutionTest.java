package com.opencrm.pricing.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@DisplayName("DRG-539 / DRG-567 Renewal CURRENT_LIST resolution tests")
class RenewalCurrentListResolutionTest {

    private static final LocalDate ACTION = LocalDate.of(2026, 8, 2);
    private static final LocalDate EFFECTIVE = LocalDate.of(2026, 11, 1);
    private static final LocalDate LINE_START = LocalDate.of(2026, 12, 15);

    @Test
    @DisplayName("CURRENT_LIST prices via PriceBookAsOfClient with uplift, cap, and floor and pins versionId + listUnit")
    void currentListPricesViaClientWithUpliftCapAndFloor() {
        PriceBookAsOfClient client = mock(PriceBookAsOfClient.class);
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE)));

        RenewalResolveService service = RenewalResolveService.withPriceBookAsOfClient(client);

        RenewalResolveRequest uncapped = new RenewalResolveRequest(
                "USD",
                new BigDecimal("40.0000"),
                new BigDecimal("200"),
                12,
                new RenewalPriceAsOfPins(ACTION, null, null, EFFECTIVE, null, null, LINE_START, null, null),
                List.of(new RenewalResolveRung(
                        RenewalUpliftRungKind.ACCOUNT, "acct-list-7", RenewalUpliftMode.UPLIFT_PCT,
                        RenewalUpliftBasis.CURRENT_LIST, new BigDecimal("7"),
                        null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-SAAS-PRO",
                "NA",
                10L,
                "EACH"
        );

        RenewalResolveResponse resp = service.resolve(uncapped);
        assertThat(resp.preview()).isTrue();
        assertThat(resp.resolution().resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertThat(resp.resolution().basis().value()).isEqualTo(RenewalUpliftBasis.CURRENT_LIST);
        assertThat(resp.resolution().basisAmount()).isEqualByComparingTo("52.0000");
        assertThat(resp.resolution().priceBookVersionId()).isEqualTo("pb-10-v4");
        assertThat(resp.resolution().listUnitAtPriceAsOf()).isEqualByComparingTo("52.0000");
        // 52.0000 * 1.07 = 55.6400; monthly = 55.64 * 200 = 11,128.00; 12m = 133,536.00
        assertThat(resp.resolution().unitPrice()).isEqualByComparingTo("55.6400");
        assertThat(resp.resolution().extendedAmount()).isEqualByComparingTo("133536.00");

        verify(client).resolveAsOf(new PriceBookAsOfClient.PriceBookAsOfQuery(
                EFFECTIVE, "SKU-SAAS-PRO", "USD", "NA", "EACH", 10L));

        // With CLAUSE maxIncreasePct=5 -> ADR D-02 caps against exitNet (40.0000 * 1.05 = 42.0000),
        // NOT against listUnit (52.0000 * 1.05 = 54.6000)
        RenewalResolveRequest capped = new RenewalResolveRequest(
                "USD",
                new BigDecimal("40.0000"),
                new BigDecimal("100"),
                12,
                new RenewalPriceAsOfPins(ACTION, null, null, EFFECTIVE, null, null, LINE_START, null, null),
                List.of(
                        new RenewalResolveRung(
                                RenewalUpliftRungKind.CLAUSE, "clause-cap-5", null, null, null,
                                new BigDecimal("5"), null, null, null, null, null, null),
                        new RenewalResolveRung(
                                RenewalUpliftRungKind.ACCOUNT, "acct-list-7", RenewalUpliftMode.UPLIFT_PCT,
                                RenewalUpliftBasis.CURRENT_LIST, new BigDecimal("7"),
                                null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-SAAS-PRO",
                "NA",
                10L,
                "EACH"
        );
        RenewalResolveResponse cappedResp = service.resolve(capped);
        assertThat(cappedResp.resolution().unitPrice()).isEqualByComparingTo("42.0000");
        assertThat(cappedResp.resolution().capApplied()).isNotNull();
        assertThat(cappedResp.resolution().capApplied().normalized()).isEqualByComparingTo("42.0000");
    }

    @Test
    @DisplayName("DRG-1020 CURRENT_LIST caps and floors bind strictly to exitNet (never listUnit), detect conflict, and fail closed when exitNet is missing")
    void currentListCapAndFloorBindStrictlyToExitNet() {
        PriceBookAsOfClient client = mock(PriceBookAsOfClient.class);
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE)));
        RenewalUpliftResolver resolver = new RenewalUpliftResolver();

        // 1. maxIncreasePct=5 on exitNet=40.0000 with CURRENT_LIST=52.0000 and minUnitAmount=50.0000:
        //    cap = 40 * 1.05 = 42.0000, floor = 50.0000 -> PRICE_PROTECTION_CONFLICT (not 54.6000!)
        RenewalUpliftRequest conflicting = new RenewalUpliftRequest(
                "USD",
                new BigDecimal("40.0000"),
                new BigDecimal("100"),
                12,
                new RenewalPriceAsOfPins(ACTION, null, null, EFFECTIVE, null, null, LINE_START, null, null),
                List.of(
                        new RenewalUpliftRung(
                                RenewalUpliftRungKind.CLAUSE, "clause-cap-5-floor-50", null, null, null,
                                new BigDecimal("5"), null, null, null, new BigDecimal("50"), null, null),
                        new RenewalUpliftRung(
                                RenewalUpliftRungKind.ACCOUNT, "acct-list-7", RenewalUpliftMode.UPLIFT_PCT,
                                RenewalUpliftBasis.CURRENT_LIST, new BigDecimal("7"),
                                null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-SAAS-PRO", "NA", 10L, "EACH");
        RenewalUpliftResult conflictResult = resolver.resolve(conflicting, client);
        assertThat(conflictResult.resolution()).isEqualTo(RenewalUpliftResolution.PRICE_PROTECTION_CONFLICT);
        assertThat(conflictResult.capBound().normalized()).isEqualByComparingTo("42.0000");
        assertThat(conflictResult.floorBound().normalized()).isEqualByComparingTo("50.0000");
        assertThat(conflictResult.unitPrice()).isNull();

        // 2. minIncreasePct=5 on exitNet=40.0000 with CURRENT_LIST=52.0000, upliftPct=0%:
        //    floor = 40 * 1.05 = 42.0000 (NOT 52 * 1.05 = 54.6000!), so candidate 52.0000 is NOT over-floored.
        RenewalUpliftRequest minIncNoOverFloor = new RenewalUpliftRequest(
                "USD",
                new BigDecimal("40.0000"),
                new BigDecimal("10"),
                12,
                new RenewalPriceAsOfPins(ACTION, null, null, EFFECTIVE, null, null, LINE_START, null, null),
                List.of(
                        new RenewalUpliftRung(
                                RenewalUpliftRungKind.CLAUSE, "clause-min-5", null, null, null,
                                null, null, null, new BigDecimal("5"), null, null, null),
                        new RenewalUpliftRung(
                                RenewalUpliftRungKind.ACCOUNT, "acct-list-0", RenewalUpliftMode.UPLIFT_PCT,
                                RenewalUpliftBasis.CURRENT_LIST, BigDecimal.ZERO,
                                null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-SAAS-PRO", "NA", 10L, "EACH");
        RenewalUpliftResult minIncResult = resolver.resolve(minIncNoOverFloor, client);
        assertThat(minIncResult.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertThat(minIncResult.floorBound().normalized()).isEqualByComparingTo("42.0000");
        assertThat(minIncResult.floorApplied()).isNull();
        assertThat(minIncResult.unitPrice()).isEqualByComparingTo("52.0000");

        // 3. When listUnit drops to 41.0000, minIncreasePct=5 still floors to exitNet * 1.05 = 42.0000 (not 41 * 1.05 = 43.0500)
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(new BigDecimal("41.0000"), "pb-10-v5", EFFECTIVE)));
        RenewalUpliftResult flooredResult = resolver.resolve(minIncNoOverFloor, client);
        assertThat(flooredResult.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertThat(flooredResult.floorBound().normalized()).isEqualByComparingTo("42.0000");
        assertThat(flooredResult.floorApplied()).isNotNull();
        assertThat(flooredResult.floorApplied().normalized()).isEqualByComparingTo("42.0000");
        assertThat(flooredResult.unitPrice()).isEqualByComparingTo("42.0000");

        // 4. Missing exitNet with active exit-net bound (default notBelowExitNet=true or maxIncreasePct) fails closed UNRESOLVED_BASIS
        RenewalUpliftRequest missingExitNet = new RenewalUpliftRequest(
                "USD",
                null,
                new BigDecimal("10"),
                12,
                new RenewalPriceAsOfPins(ACTION, null, null, EFFECTIVE, null, null, LINE_START, null, null),
                List.of(
                        new RenewalUpliftRung(
                                RenewalUpliftRungKind.CLAUSE, "clause-cap-5", null, null, null,
                                new BigDecimal("5"), null, null, null, null, null, null),
                        new RenewalUpliftRung(
                                RenewalUpliftRungKind.ACCOUNT, "acct-list-7", RenewalUpliftMode.UPLIFT_PCT,
                                RenewalUpliftBasis.CURRENT_LIST, new BigDecimal("7"),
                                null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-SAAS-PRO", "NA", 10L, "EACH");
        RenewalUpliftResult missingExitResult = resolver.resolve(missingExitNet, client);
        assertThat(missingExitResult.resolution()).isEqualTo(RenewalUpliftResolution.UNRESOLVED_BASIS);
        assertThat(missingExitResult.unitPrice()).isNull();
    }

    @Test
    @DisplayName("CURRENT_LIST fails closed with 422 UNRESOLVED_BASIS on client miss, outage, or absent client")
    void currentListFailsClosedOnMissOutageOrAbsentClient() {
        RenewalResolveRequest req = new RenewalResolveRequest(
                "USD",
                new BigDecimal("40.0000"),
                new BigDecimal("200"),
                12,
                new RenewalPriceAsOfPins(ACTION, null, null, EFFECTIVE, null, null, LINE_START, null, null),
                List.of(new RenewalResolveRung(
                        RenewalUpliftRungKind.ACCOUNT, "acct-list-7", RenewalUpliftMode.UPLIFT_PCT,
                        RenewalUpliftBasis.CURRENT_LIST, new BigDecimal("7"),
                        null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-MISSING",
                "APAC",
                null,
                "EACH"
        );

        // 1. Client returns empty (0 or >1 match, 422, 500, or timeout)
        PriceBookAsOfClient emptyClient = mock(PriceBookAsOfClient.class);
        when(emptyClient.resolveAsOf(any())).thenReturn(Optional.empty());
        assertUnresolvedBasis(() -> RenewalResolveService.withPriceBookAsOfClient(emptyClient).resolve(req));

        // 2. Client throws runtime error
        PriceBookAsOfClient failingClient = mock(PriceBookAsOfClient.class);
        when(failingClient.resolveAsOf(any())).thenThrow(new RuntimeException("connection reset"));
        assertUnresolvedBasis(() -> RenewalResolveService.withPriceBookAsOfClient(failingClient).resolve(req));

        // 3. No PriceBookAsOfClient bean registered
        assertUnresolvedBasis(() -> RenewalResolveService.withoutPriceBookClient().resolve(req));
    }

    @Test
    @DisplayName("DRG-1020 CURRENT_LIST rejects mismatched currency, cross-region, wrong priceBookId, and inactive price books fail-closed")
    void currentListRejectsMismatchedCurrencyRegionPriceBookIdOrInactiveBook() {
        RenewalResolveRequest req = new RenewalResolveRequest(
                "USD",
                new BigDecimal("40.0000"),
                new BigDecimal("100"),
                12,
                new RenewalPriceAsOfPins(ACTION, null, null, EFFECTIVE, null, null, LINE_START, null, null),
                List.of(new RenewalResolveRung(
                        RenewalUpliftRungKind.ACCOUNT, "acct-list-7", RenewalUpliftMode.UPLIFT_PCT,
                        RenewalUpliftBasis.CURRENT_LIST, new BigDecimal("7"),
                        null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-SAAS-PRO",
                "NA",
                10L,
                "EACH"
        );

        // Wrong currency (EUR instead of USD)
        PriceBookAsOfClient wrongCurrency = mock(PriceBookAsOfClient.class);
        when(wrongCurrency.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE, "EUR", "NA", 10L, true)));
        assertUnresolvedBasis(() -> RenewalResolveService.withPriceBookAsOfClient(wrongCurrency).resolve(req));

        // Cross-region (EMEA instead of NA)
        PriceBookAsOfClient wrongRegion = mock(PriceBookAsOfClient.class);
        when(wrongRegion.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE, "USD", "EMEA", 10L, true)));
        assertUnresolvedBasis(() -> RenewalResolveService.withPriceBookAsOfClient(wrongRegion).resolve(req));

        // Wrong priceBookId (99 instead of 10)
        PriceBookAsOfClient wrongBook = mock(PriceBookAsOfClient.class);
        when(wrongBook.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-99-v1", EFFECTIVE, "USD", "NA", 99L, true)));
        assertUnresolvedBasis(() -> RenewalResolveService.withPriceBookAsOfClient(wrongBook).resolve(req));

        // Inactive price book
        PriceBookAsOfClient inactiveBook = mock(PriceBookAsOfClient.class);
        when(inactiveBook.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE, "USD", "NA", 10L, false)));
        assertUnresolvedBasis(() -> RenewalResolveService.withPriceBookAsOfClient(inactiveBook).resolve(req));
    }

    @Test
    @DisplayName("LIST_LESS_CONTRACTED_DISCOUNT without prior-list pin remains 422 UNRESOLVED_BASIS")
    void listLessContractedDiscountRemainsUnresolvedBasis() {
        PriceBookAsOfClient client = mock(PriceBookAsOfClient.class);
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE)));

        RenewalResolveRequest req = new RenewalResolveRequest(
                "USD",
                new BigDecimal("40.0000"),
                new BigDecimal("200"),
                12,
                new RenewalPriceAsOfPins(ACTION, "pb-50", new BigDecimal("50"),
                        EFFECTIVE, "pb-52", new BigDecimal("52"), LINE_START, "pb-60", new BigDecimal("60")),
                List.of(new RenewalResolveRung(
                        RenewalUpliftRungKind.ACCOUNT, "acct-llcd", RenewalUpliftMode.UPLIFT_PCT,
                        RenewalUpliftBasis.LIST_LESS_CONTRACTED_DISCOUNT, new BigDecimal("7"),
                        null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                "SKU-SAAS-PRO",
                null,
                null,
                null
        );

        assertUnresolvedBasis(() -> RenewalResolveService.withPriceBookAsOfClient(client).resolve(req));
    }

    @Test
    @DisplayName("controller accepts optional productExternalId/region/priceBookId/unitOfMeasure while still rejecting tenantId")
    void controllerWireContractSupportsCurrentListAndStillRejectsUnknownFields() throws Exception {
        PriceBookAsOfClient client = mock(PriceBookAsOfClient.class);
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE)));

        RenewalResolveService service = RenewalResolveService.withPriceBookAsOfClient(client);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RenewalResolveController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new RenewalResolveRequestConverter(), new JacksonJsonHttpMessageConverter())
                .addFilters(new RenewalResolveBodyLimitFilter())
                .build();

        String body = """
                {
                  "currency": "USD",
                  "exitNet": 40.0000,
                  "quantity": 100,
                  "termMonths": 12,
                  "productExternalId": "SKU-SAAS-PRO",
                  "region": "NA",
                  "priceBookId": 10,
                  "unitOfMeasure": "EACH",
                  "pins": {
                    "actionDate": "2026-08-02",
                    "effectiveDate": "2026-11-01",
                    "lineStart": "2026-12-15"
                  },
                  "rungs": [
                    {
                      "kind": "ACCOUNT",
                      "sourceId": "acct-list-5",
                      "mode": "UPLIFT_PCT",
                      "basis": "CURRENT_LIST",
                      "upliftPercentPoints": 5
                    }
                  ]
                }
                """;

        mvc.perform(post(RenewalResolveController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.preview").value(true))
                .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                .andExpect(jsonPath("$.data.resolution.priceBookVersionId").value("pb-10-v4"))
                .andExpect(jsonPath("$.data.resolution.unitPrice").value(54.6));

        String withUnknownTenant = body.replace("\"currency\"", "\"tenantId\": \"spoof\", \"currency\"");
        mvc.perform(post(RenewalResolveController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withUnknownTenant))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));
    }

    private static void assertUnresolvedBasis(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });
    }
}
