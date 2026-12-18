package com.opencrm.pricing.renewal;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-567 / DEC-048 L6-R03 tests covering 5-rung merge attribution, overrideUnitAmount bounds,
 * priceLockUntil (March 31 lock / April 1 change), upliftAlreadyApplied, window filtering,
 * LIST_LESS_CONTRACTED_DISCOUNT, and START_FROM_SCRATCH.
 */
@Tag("unit")
@DisplayName("DRG-567 / L6-R03 Renewal Resolver Extensions")
class RenewalL6R03ExtensionsTest {

    private static final LocalDate MARCH_31 = LocalDate.of(2027, 3, 31);
    private static final LocalDate APRIL_1 = LocalDate.of(2027, 4, 1);

    private static final RenewalPriceAsOfPins PINS = new RenewalPriceAsOfPins(
            LocalDate.of(2027, 1, 15), "pb-action-v1", new BigDecimal("115.0000"),
            APRIL_1, "pb-eff-v1", new BigDecimal("120.0000"),
            APRIL_1, "pb-start-v1", new BigDecimal("120.0000"));

    private final RenewalUpliftResolver resolver = new RenewalUpliftResolver();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = buildMvc(RenewalResolveService.withoutPriceBookClient());
    }

    private static MockMvc buildMvc(RenewalResolveService service) {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(new RenewalResolveController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new RenewalResolveRequestConverter(), new JacksonJsonHttpMessageConverter())
                .addFilters(new RenewalResolveBodyLimitFilter())
                .build();
    }

    private org.springframework.test.web.servlet.ResultActions preview(String pins, String fields, String rungs)
            throws Exception {
        return mvc.perform(post(RenewalResolveController.PATH).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"currency":"USD","exitNet":100,"quantity":1,"termMonths":12,
                         "pins":{%s}, %s "rungs":[%s]}
                        """.formatted(pins, fields, rungs)));
    }

    private static final String EFFECTIVE = """
            "effectiveDate":"2027-04-01","effectivePriceBookVersionId":"v1"
            """;

    @Test
    void lowerOverridesCannotReplaceModeOrRateOrProvideAMissingRate() throws Exception {
        preview(EFFECTIVE, "", """
                {"kind":"CLAUSE","sourceId":"mode","mode":"UPLIFT_PCT"},
                {"kind":"LINE","sourceId":"amount","overrideUnitAmount":106},
                {"kind":"AGREEMENT","sourceId":"rate","upliftPercentPoints":7}
                """).andExpect(jsonPath("$.data.resolution.unitPrice").value(107))
                .andExpect(jsonPath("$.data.resolution.appliedRuleOrPolicyId").value("rate"));
        preview(EFFECTIVE, "", """
                {"kind":"CLAUSE","sourceId":"rate","upliftPercentPoints":7},
                {"kind":"LINE","sourceId":"amount","overrideUnitAmount":106},
                {"kind":"AGREEMENT","sourceId":"mode","mode":"UPLIFT_PCT"}
                """).andExpect(jsonPath("$.data.resolution.unitPrice").value(107));
        preview(EFFECTIVE, "", """
                {"kind":"CLAUSE","sourceId":"mode","mode":"UPLIFT_PCT"},
                {"kind":"LINE","sourceId":"amount","overrideUnitAmount":106}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_UPLIFT"));
    }

    @Test
    void sameNeedsStrictlyHigherOverrideAndTheActualSourceIsRecorded() throws Exception {
        preview(EFFECTIVE, "", """
                {"kind":"LINE","sourceId":"mode","mode":"SAME","overrideUnitAmount":106}
                """).andExpect(jsonPath("$.data.resolution.unitPrice").value(100))
                .andExpect(jsonPath("$.data.resolution.overrideUnitAmount").doesNotExist());
        for (String mode : List.of("SAME", "UPLIFT_PCT")) {
            preview(EFFECTIVE, "", """
                    {"kind":"CLAUSE","sourceId":"amount","overrideUnitAmount":106},
                    {"kind":"LINE","sourceId":"mode","mode":"%s","upliftPercentPoints":7}
                    """.formatted(mode)).andExpect(jsonPath("$.data.resolution.unitPrice").value(106))
                    .andExpect(jsonPath("$.data.resolution.appliedRuleOrPolicyId").value("amount"));
        }
    }

    @Test
    void heldExitNetStillRespectsPriceCapAndAbsoluteMinimumWithoutAnotherIncrease() throws Exception {
        for (String hold : List.of("lock", "already")) {
            String fields = hold.equals("already") ? "\"upliftAlreadyApplied\":true," : "";
            String lock = hold.equals("lock") ? "\"priceLockUntil\":\"2027-04-01\"," : "";
            String rungs = """
                    {"kind":"CLAUSE","sourceId":"mode","mode":"UPLIFT_PCT",%s"minIncreasePct":8,"maxIncreasePct":5},
                    {"kind":"RULES","sourceId":"unapplied","upliftPercentPoints":7}
                    """.formatted(lock);
            preview(EFFECTIVE, fields, rungs).andExpect(jsonPath("$.data.resolution.unitPrice").value(100))
                    .andExpect(jsonPath("$.data.resolution.rulesSuppliedPercent").value(false))
                    .andExpect(jsonPath("$.data.resolution.explanationCode").doesNotExist())
                    .andExpect(jsonPath("$.data.resolution.appliedRuleOrPolicyId").value("mode"));
            for (String mode : List.of("UPLIFT_PCT", "SAME")) {
                preview(EFFECTIVE, fields, """
                        {"kind":"CLAUSE","sourceId":"guard","mode":"%s",%s"minUnitAmount":101,"upliftPercentPoints":5}
                        """.formatted(mode, lock))
                        .andExpect(jsonPath("$.data.resolution.resolution").value("PRICE_PROTECTION_CONFLICT"));
                preview(EFFECTIVE + ",\"effectiveListUnit\":95", fields, """
                        {"kind":"CLAUSE","sourceId":"guard","mode":"%s",%s"notAboveList":true,
                         "notBelowExitNet":false,"upliftPercentPoints":5,"overrideUnitAmount":90}
                        """.formatted(mode, lock))
                        .andExpect(jsonPath("$.data.resolution.resolution").value("PRICE_PROTECTION_CONFLICT"));
            }
        }
    }

    @Test
    void selectedLineStartEvaluatesLocksAndWindowsWithoutAnEffectiveDate() throws Exception {
        String rungs = """
                {"kind":"CLAUSE","sourceId":"future","mode":"UPLIFT_PCT","upliftPercentPoints":8,"effectiveFrom":"2027-04-01"},
                {"kind":"LINE","sourceId":"line","mode":"UPLIFT_PCT","priceAsOf":"LINE_START",
                 "priceLockUntil":"2027-03-31","upliftPercentPoints":6}
                """;
        String pins = """
                "actionDate":"2027-04-02","lineStart":"2027-03-31","lineStartPriceBookVersionId":"line-v1"
                """;
        preview(pins, "", rungs).andExpect(jsonPath("$.data.resolution.unitPrice").value(100))
                .andExpect(jsonPath("$.data.resolution.priceLocked").value(true))
                .andExpect(jsonPath("$.data.resolution.mode.sourceId").value("line"));
        preview(pins, "\"effectiveOn\":\"2027-04-01\",", rungs)
                .andExpect(jsonPath("$.data.resolution.unitPrice").value(108));
        preview("", "", """
                {"kind":"CLAUSE","sourceId":"mode","mode":"START_FROM_SCRATCH","effectiveFrom":"2027-04-01"}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_BASIS"));
        preview("", "", """
                {"kind":"CLAUSE","sourceId":"mode","mode":"UPLIFT_PCT","priceLockUntil":"2027-04-01"}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_BASIS"));
    }

    @Test
    void conflictingPinSelectionsCannotReviveAnExpiredClause() throws Exception {
        preview("""
                "actionDate":"2027-04-02","actionPriceBookVersionId":"action-v1",
                "lineStart":"2027-03-31","lineStartPriceBookVersionId":"line-v1"
                """, "", """
                {"kind":"CLAUSE","sourceId":"expired","priceAsOf":"ACTION_DATE","effectiveTo":"2027-04-01",
                 "mode":"UPLIFT_PCT","upliftPercentPoints":8},
                {"kind":"LINE","sourceId":"line","mode":"SAME","priceAsOf":"LINE_START"}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_BASIS"));
    }

    @Test
    void nullRungIsAValidationErrorAtBothBoundaries() throws Exception {
        preview(EFFECTIVE, "", "null").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        var request = new RenewalResolveRequest("USD", BigDecimal.TEN, BigDecimal.ONE, 12, PINS,
                java.util.Collections.singletonList(null));
        assertThatThrownBy(() -> RenewalResolveService.withoutPriceBookClient().resolve(request))
                .isInstanceOfSatisfying(com.opencrm.common.exception.BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("VALIDATION_ERROR"));
    }

    @Nested
    @DisplayName("L6-R03 core scenario: $100 with CLAUSE UPLIFT_PCT, LINE 7%, AGREEMENT cap 5%, ACCOUNT SAME -> $105.0000")
    class L6R03CoreScenario {

        @Test
        @DisplayName("Resolver returns $105.0000 with all 3 winning field sources (CLAUSE mode, LINE percent, AGREEMENT cap)")
        void resolverReturns105WithAllThreeWinningFieldSources() {
            RenewalUpliftRequest request = new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.CLAUSE, "clause-mode-1",
                                    RenewalUpliftMode.UPLIFT_PCT, null, null,
                                    null, null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.LINE, "line-pct-7",
                                    null, null, new BigDecimal("7"),
                                    null, null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.AGREEMENT, "agr-cap-5",
                                    null, null, null,
                                    new BigDecimal("5"), null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.ACCOUNT, "acct-same",
                                    RenewalUpliftMode.SAME, null, null,
                                    null, null, null, null, null, null, null)));

            RenewalUpliftResult result = resolver.resolve(request);

            assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(result.unitPrice()).isEqualByComparingTo("105.0000");
            assertThat(result.unitPrice().scale()).isEqualTo(4);
            assertThat(result.mode()).isEqualTo(
                    new FieldSource<>(RenewalUpliftMode.UPLIFT_PCT, RenewalUpliftRungKind.CLAUSE, "clause-mode-1"));
            assertThat(result.percentPoints().rung()).isEqualTo(RenewalUpliftRungKind.LINE);
            assertThat(result.percentPoints().sourceId()).isEqualTo("line-pct-7");
            assertThat(result.percentPoints().value()).isEqualByComparingTo("7");
            assertThat(result.maxIncreasePct().rung()).isEqualTo(RenewalUpliftRungKind.AGREEMENT);
            assertThat(result.maxIncreasePct().sourceId()).isEqualTo("agr-cap-5");
            assertThat(result.maxIncreasePct().value()).isEqualByComparingTo("5");
            assertThat(result.capApplied()).isNotNull();
            assertThat(result.capApplied().normalized()).isEqualByComparingTo("105.0000");
            assertThat(result.clauseId()).isEqualTo("clause-mode-1");
            assertThat(result.priceLocked()).isFalse();
            assertThat(result.upliftAlreadyApplied()).isFalse();
            assertThat(result.startFromScratch()).isFalse();
        }

        @Test
        @DisplayName("MockMvc POST /internal/v1/pricing/renewals/resolve returns $105.0000 and all 3 winning field sources")
        void controllerReturns105WithAllThreeWinningFieldSources() throws Exception {
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1",
                                        "effectiveListUnit": 120.0000
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-mode-1", "mode": "UPLIFT_PCT"},
                                        {"kind": "LINE", "sourceId": "line-pct-7", "upliftPercentPoints": 7},
                                        {"kind": "AGREEMENT", "sourceId": "agr-cap-5", "maxIncreasePct": 5},
                                        {"kind": "ACCOUNT", "sourceId": "acct-same", "mode": "SAME"}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.preview").value(true))
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(105.0))
                    .andExpect(jsonPath("$.data.resolution.mode.value").value("UPLIFT_PCT"))
                    .andExpect(jsonPath("$.data.resolution.mode.rung").value("CLAUSE"))
                    .andExpect(jsonPath("$.data.resolution.mode.sourceId").value("clause-mode-1"))
                    .andExpect(jsonPath("$.data.resolution.percentPoints.value").value(7))
                    .andExpect(jsonPath("$.data.resolution.percentPoints.rung").value("LINE"))
                    .andExpect(jsonPath("$.data.resolution.percentPoints.sourceId").value("line-pct-7"))
                    .andExpect(jsonPath("$.data.resolution.maxIncreasePct.value").value(5))
                    .andExpect(jsonPath("$.data.resolution.maxIncreasePct.rung").value("AGREEMENT"))
                    .andExpect(jsonPath("$.data.resolution.maxIncreasePct.sourceId").value("agr-cap-5"))
                    .andExpect(jsonPath("$.data.resolution.capApplied.normalized").value(105.0))
                    .andExpect(jsonPath("$.data.resolution.priceLocked").value(false))
                    .andExpect(jsonPath("$.data.resolution.upliftAlreadyApplied").value(false))
                    .andExpect(jsonPath("$.data.resolution.startFromScratch").value(false));
        }

        @Test
        @DisplayName("Missing mode -> 422 UNRESOLVED_RENEWAL_MODE (even if RULES supplies mode), missing rate -> 422 UNRESOLVED_UPLIFT, explicit SAME -> $100.0000")
        void missingModeAndMissingRateAndExplicitSame() throws Exception {
            // Missing mode with RULES attempting to set mode, overrideUnitAmount, and priceLockUntil
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {
                                          "kind": "RULES",
                                          "sourceId": "rule-1",
                                          "mode": "UPLIFT_PCT",
                                          "upliftPercentPoints": 5,
                                          "overrideUnitAmount": 103.00,
                                          "priceLockUntil": "2027-12-31"
                                        }
                                      ]
                                    }
                                    """))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_RENEWAL_MODE"));

            // Missing uplift rate -> 422 UNRESOLVED_UPLIFT
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-mode", "mode": "UPLIFT_PCT"}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_UPLIFT"));

            // Explicit SAME -> $100.0000
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "ACCOUNT", "sourceId": "acct-same", "mode": "SAME"}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(100.0));
        }
    }

    @Nested
    @DisplayName("overrideUnitAmount bounds & PRICE_PROTECTION_CONFLICT")
    class OverrideUnitAmountTests {

        @Test
        @DisplayName("overrideUnitAmount within bounds prices at override without requiring percentPoints")
        void overrideWithinBoundsPricesWithoutPercent() throws Exception {
            RenewalUpliftRequest request = new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.CLAUSE, "clause-ovr",
                                    null, null, null,
                                    null, null, null, null, null, null, null,
                                    new BigDecimal("103.25"), null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.AGREEMENT, "agr-cap-5",
                                    RenewalUpliftMode.UPLIFT_PCT, null, null,
                                    new BigDecimal("5"), null, null, null, null, null, null)));

            RenewalUpliftResult result = resolver.resolve(request);

            assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(result.unitPrice()).isEqualByComparingTo("103.2500");
            assertThat(result.unitPrice().scale()).isEqualTo(4);
            assertThat(result.overrideUnitAmount().rung()).isEqualTo(RenewalUpliftRungKind.CLAUSE);
            assertThat(result.overrideUnitAmount().sourceId()).isEqualTo("clause-ovr");
            assertThat(result.overrideUnitAmount().value()).isEqualByComparingTo("103.25");
            assertThat(result.clauseId()).isEqualTo("clause-ovr");

            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-ovr", "overrideUnitAmount": 103.25},
                                        {"kind": "AGREEMENT", "sourceId": "agr-cap-5", "mode": "UPLIFT_PCT", "maxIncreasePct": 5}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(103.25))
                    .andExpect(jsonPath("$.data.resolution.overrideUnitAmount.rung").value("CLAUSE"));
        }

        @Test
        @DisplayName("overrideUnitAmount above cap or below floor returns PRICE_PROTECTION_CONFLICT with unitPrice=null")
        void outOfBoundsOverrideReturnsPriceProtectionConflict() throws Exception {
            // Above cap ($106 > $105)
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-ovr-hi", "overrideUnitAmount": 106.00},
                                        {"kind": "AGREEMENT", "sourceId": "agr-cap-5", "mode": "UPLIFT_PCT", "maxIncreasePct": 5}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICE_PROTECTION_CONFLICT"))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").doesNotExist())
                    .andExpect(jsonPath("$.data.resolution.capBound.normalized").value(105.0));

            // Below floor ($95 < $100 default notBelowExitNet) on SAME mode
            RenewalUpliftResult belowFloor = resolver.resolve(new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(new RenewalUpliftRung(
                            RenewalUpliftRungKind.CLAUSE, "clause-ovr-lo",
                            null, null, null,
                            null, null, null, null, null, null, null,
                            new BigDecimal("95.00"), null, null, null),
                            new RenewalUpliftRung(RenewalUpliftRungKind.LINE, "line-same", RenewalUpliftMode.SAME,
                                    null, null, null, null, null, null, null, null, null))));

            assertThat(belowFloor.resolution()).isEqualTo(RenewalUpliftResolution.PRICE_PROTECTION_CONFLICT);
            assertThat(belowFloor.unitPrice()).isNull();
            assertThat(belowFloor.floorBound().normalized()).isEqualByComparingTo("100.0000");

            // Negative override rejected
            assertThatThrownBy(() -> resolver.resolve(new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(new RenewalUpliftRung(
                            RenewalUpliftRungKind.LINE, "line-neg",
                            RenewalUpliftMode.UPLIFT_PCT, null, new BigDecimal("5"),
                            null, null, null, null, null, null, null,
                            new BigDecimal("-1.00"), null, null, null)))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("override");
        }
    }

    @Nested
    @DisplayName("priceLockUntil (March 31 holds, April 1 changes), upliftAlreadyApplied, and rung window filtering")
    class PriceLockAndOnceOnlyAndWindowTests {

        @Test
        @DisplayName("priceLockUntil=2027-03-31 holds $100.0000 on 2027-03-31 and changes to $105.0000 on 2027-04-01")
        void march31LockHoldsAndApril1Changes() throws Exception {
            List<RenewalUpliftRung> rungs = List.of(
                    new RenewalUpliftRung(
                            RenewalUpliftRungKind.CLAUSE, "clause-lock",
                            RenewalUpliftMode.UPLIFT_PCT, null, null,
                            null, null, null, null, null, null, null,
                            null, MARCH_31, null, null),
                    new RenewalUpliftRung(
                            RenewalUpliftRungKind.LINE, "line-7",
                            null, null, new BigDecimal("7"),
                            null, null, null, null, null, null, null),
                    new RenewalUpliftRung(
                            RenewalUpliftRungKind.AGREEMENT, "agr-cap-5",
                            null, null, null,
                            new BigDecimal("5"), null, null, null, null, null, null));

            RenewalUpliftResult locked = resolver.resolve(new RenewalUpliftRequest(
                    "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 12, PINS, rungs,
                    null, null, null, null, MARCH_31, null, null));
            assertThat(locked.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(locked.unitPrice()).isEqualByComparingTo("100.0000");
            assertThat(locked.priceLocked()).isTrue();
            assertThat(locked.priceLockUntil()).isEqualTo(
                    new FieldSource<>(MARCH_31, RenewalUpliftRungKind.CLAUSE, "clause-lock"));
            assertThat(locked.capApplied()).isNull();
            assertThat(locked.floorApplied()).isNull();
            assertThat(locked.clauseId()).isEqualTo("clause-lock");

            RenewalUpliftResult unlocked = resolver.resolve(new RenewalUpliftRequest(
                    "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 12, PINS, rungs,
                    null, null, null, null, APRIL_1, null, null));
            assertThat(unlocked.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(unlocked.unitPrice()).isEqualByComparingTo("105.0000");
            assertThat(unlocked.priceLocked()).isFalse();
            assertThat(unlocked.capApplied().normalized()).isEqualByComparingTo("105.0000");

            // Wire verification on March 31 vs April 1
            String template = """
                    {
                      "currency": "USD",
                      "exitNet": 100.0000,
                      "quantity": 1,
                      "termMonths": 12,
                      "effectiveOn": "%s",
                      "pins": {
                        "effectiveDate": "2027-04-01",
                        "effectivePriceBookVersionId": "pb-eff-v1"
                      },
                      "rungs": [
                        {"kind": "CLAUSE", "sourceId": "clause-lock", "mode": "UPLIFT_PCT", "priceLockUntil": "2027-03-31"},
                        {"kind": "LINE", "sourceId": "line-7", "upliftPercentPoints": 7},
                        {"kind": "AGREEMENT", "sourceId": "agr-cap-5", "maxIncreasePct": 5}
                      ]
                    }
                    """;

            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(template.formatted("2027-03-31")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(100.0))
                    .andExpect(jsonPath("$.data.resolution.priceLocked").value(true));

            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(template.formatted("2027-04-01")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(105.0))
                    .andExpect(jsonPath("$.data.resolution.priceLocked").value(false));
        }

        @Test
        @DisplayName("upliftAlreadyApplied=true holds $100.0000 so first uplift is applied once")
        void upliftAlreadyAppliedHoldsAtExitNet() throws Exception {
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "effectiveOn": "2027-04-01",
                                      "upliftAlreadyApplied": true,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-1", "mode": "UPLIFT_PCT"},
                                        {"kind": "LINE", "sourceId": "line-7", "upliftPercentPoints": 7},
                                        {"kind": "AGREEMENT", "sourceId": "agr-cap-5", "maxIncreasePct": 5}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(100.0))
                    .andExpect(jsonPath("$.data.resolution.upliftAlreadyApplied").value(true))
                    .andExpect(jsonPath("$.data.resolution.capApplied").doesNotExist())
                    .andExpect(jsonPath("$.data.resolution.floorApplied").doesNotExist());
        }

        @Test
        @DisplayName("Rungs outside [effectiveFrom, effectiveTo] for effectiveOn are skipped; active duplicates still rejected")
        void windowFilteringSkipsInactiveRungs() {
            RenewalUpliftRequest request = new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(
                            // Expired CLAUSE rung (ended 2027-03-31) should be skipped on 2027-04-01
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.CLAUSE, "clause-expired",
                                    RenewalUpliftMode.SAME, null, null,
                                    null, null, null, null, null, null, null,
                                    null, null, LocalDate.of(2026, 4, 1), MARCH_31),
                            // Active CLAUSE rung starting 2027-04-01 takes effect without duplicate conflict
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.CLAUSE, "clause-active",
                                    RenewalUpliftMode.UPLIFT_PCT, null, new BigDecimal("5"),
                                    null, null, null, null, null, null, null,
                                    null, null, APRIL_1, LocalDate.of(2028, 3, 31)),
                            // Future LINE rung starting 2027-05-01 should be skipped
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.LINE, "line-future",
                                    null, null, new BigDecimal("9"),
                                    null, null, null, null, null, null, null,
                                    null, null, LocalDate.of(2027, 5, 1), null)),
                    null, null, null, null, APRIL_1, null, null);

            RenewalUpliftResult result = resolver.resolve(request);
            assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(result.unitPrice()).isEqualByComparingTo("105.0000");
            assertThat(result.mode().sourceId()).isEqualTo("clause-active");
            assertThat(result.percentPoints().sourceId()).isEqualTo("clause-active");
        }
    }

    @Nested
    @DisplayName("LIST_LESS_CONTRACTED_DISCOUNT")
    class ListLessContractedDiscountTests {

        @Test
        @DisplayName("Computes discounted-list uplift via PriceBookAsOfClient and via trusted pin; fails closed without priorListUnit")
        void listLessContractedDiscountComputesExactAndFailsClosedWithoutPriorList() throws Exception {
            // 1. Via PriceBookAsOfClient: priorList=100, exitNet=80 (20% discount), currentList=120 -> basis=96, +5% -> 100.8000
            PriceBookAsOfClient client = mock(PriceBookAsOfClient.class);
            when(client.resolveAsOf(any())).thenReturn(Optional.of(
                    new PriceBookAsOfClient.ResolvedAsOfPrice(new BigDecimal("120.0000"), "pb-2027-v2", APRIL_1)));

            RenewalUpliftRequest withClient = new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("80.0000"),
                    new BigDecimal("10"),
                    12,
                    PINS,
                    List.of(new RenewalUpliftRung(
                            RenewalUpliftRungKind.ACCOUNT, "acct-llcd",
                            RenewalUpliftMode.UPLIFT_PCT, RenewalUpliftBasis.LIST_LESS_CONTRACTED_DISCOUNT,
                            new BigDecimal("5"), null, null, null, null, null, RenewalPriceAsOf.EFFECTIVE_DATE, null)),
                    "SKU-PRO", "NA", 10L, "EACH",
                    APRIL_1, false, new BigDecimal("100.0000"));

            RenewalUpliftResult priced = resolver.resolve(withClient, client);
            assertThat(priced.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(priced.basis().value()).isEqualTo(RenewalUpliftBasis.LIST_LESS_CONTRACTED_DISCOUNT);
            assertThat(priced.basisAmount()).isEqualByComparingTo("96.0000");
            assertThat(priced.unitPrice()).isEqualByComparingTo("100.8000");
            assertThat(priced.priceBookVersionId()).isEqualTo("pb-2027-v2");

            // 2. Via trusted pin (sku=null) through MockMvc + exitNet-based cap clamping 100.80 down to 80*1.10=88.0000
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 80.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "effectiveOn": "2027-04-01",
                                      "priorListUnit": 100.0000,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1",
                                        "effectiveListUnit": 120.0000
                                      },
                                      "rungs": [
                                        {
                                          "kind": "ACCOUNT",
                                          "sourceId": "acct-llcd",
                                          "mode": "UPLIFT_PCT",
                                          "basis": "LIST_LESS_CONTRACTED_DISCOUNT",
                                          "upliftPercentPoints": 5,
                                          "maxIncreasePct": 10
                                        }
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                    .andExpect(jsonPath("$.data.resolution.basisAmount").value(96.0))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(88.0))
                    .andExpect(jsonPath("$.data.resolution.capApplied.normalized").value(88.0));

            // 3. Missing priorListUnit -> 422 UNRESOLVED_BASIS
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 80.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1",
                                        "effectiveListUnit": 120.0000
                                      },
                                      "rungs": [
                                        {
                                          "kind": "ACCOUNT",
                                          "sourceId": "acct-llcd",
                                          "mode": "UPLIFT_PCT",
                                          "basis": "LIST_LESS_CONTRACTED_DISCOUNT",
                                          "upliftPercentPoints": 5
                                        }
                                      ]
                                    }
                                    """))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_BASIS"));
        }
    }

    @Nested
    @DisplayName("START_FROM_SCRATCH")
    class StartFromScratchTests {

        @Test
        @DisplayName("START_FROM_SCRATCH returns distinct START_FROM_SCRATCH resolution (startFromScratch=true, unitPrice=null, HTTP 200)")
        void startFromScratchReturnsDistinct200Preview() throws Exception {
            RenewalUpliftResult result = resolver.resolve(new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(new RenewalUpliftRung(
                            RenewalUpliftRungKind.CLAUSE, "clause-scratch",
                            RenewalUpliftMode.START_FROM_SCRATCH, null, null,
                            null, null, null, null, null, null, null))));

            assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.START_FROM_SCRATCH);
            assertThat(result.startFromScratch()).isTrue();
            assertThat(result.basis().value()).isEqualTo(RenewalUpliftBasis.CURRENT_LIST);
            assertThat(result.basis().fromDefault()).isTrue();
            assertThat(result.unitPrice()).isNull();
            assertThat(result.extendedAmount()).isNull();
            assertThat(result.flatPeriodCount()).isNull();
            assertThat(result.appliedRuleOrPolicyId()).isEqualTo("clause-scratch");
            assertThat(result.rulesSuppliedPercent()).isFalse();

            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-04-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-scratch", "mode": "START_FROM_SCRATCH"}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.preview").value(true))
                    .andExpect(jsonPath("$.data.resolution.resolution").value("START_FROM_SCRATCH"))
                    .andExpect(jsonPath("$.data.resolution.startFromScratch").value(true))
                    .andExpect(jsonPath("$.data.resolution.basis.value").value("CURRENT_LIST"))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").doesNotExist())
                    .andExpect(jsonPath("$.data.resolution.extendedAmount").doesNotExist())
                    .andExpect(jsonPath("$.data.resolution.flatPeriodCount").doesNotExist());
        }
    }
}
