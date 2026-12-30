package com.opencrm.pricing.renewal;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-567 verification of approved renewal-basis rules on the pricing-service resolver:
 * LIST_LESS_CONTRACTED_DISCOUNT (ADR D-01), caps/floors, price-as-of, precedence, and
 * once-only uplift on replay.
 */
@Tag("unit")
@DisplayName("DRG-567 renewal-basis rule verification")
class RenewalDrg567RuleVerificationTest {

    private static final LocalDate ACTION = LocalDate.of(2026, 8, 2);
    private static final LocalDate EFFECTIVE = LocalDate.of(2026, 11, 1);
    private static final LocalDate LINE_START = LocalDate.of(2026, 12, 15);
    private static final LocalDate MARCH_31 = LocalDate.of(2027, 3, 31);
    private static final LocalDate APRIL_1 = LocalDate.of(2027, 4, 1);

    private static final RenewalPriceAsOfPins SCENARIO_PINS = new RenewalPriceAsOfPins(
            ACTION, "pb-50", new BigDecimal("50.0000"),
            EFFECTIVE, "pb-52", new BigDecimal("52.0000"),
            LINE_START, "pb-dec", new BigDecimal("60.0000"));

    private static final RenewalPriceAsOfPins T04_PINS = new RenewalPriceAsOfPins(
            LocalDate.of(2027, 1, 15), "pb-action-v1", new BigDecimal("115.0000"),
            APRIL_1, "pb-eff-v1", new BigDecimal("120.0000"),
            APRIL_1, "pb-start-v1", new BigDecimal("120.0000"));

    private final RenewalUpliftResolver resolver = new RenewalUpliftResolver();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(
                        new RenewalResolveController(RenewalResolveService.withoutPriceBookClient()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new RenewalResolveRequestConverter(), new JacksonJsonHttpMessageConverter())
                .addFilters(new RenewalResolveBodyLimitFilter())
                .build();
    }

    @Test
    @DisplayName("ADR D-01 LIST_LESS scenario 1: 52 × 0.80 × 1.07 = 44.5120 on the effective-date book")
    void listLessContractedDiscountMatchesAdrWorkedExample() {
        RenewalUpliftResult result = resolver.resolve(listLessRequest(
                "40.0000", "50.0000", SCENARIO_PINS, null,
                accountListLess("acct-llcd", "7")));

        assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertThat(result.basis().value()).isEqualTo(RenewalUpliftBasis.LIST_LESS_CONTRACTED_DISCOUNT);
        assertThat(result.basisAmount()).isEqualByComparingTo("41.6000");
        assertUnit(result.unitPrice(), "44.5120");
        assertThat(result.priceAsOf().value()).isEqualTo(RenewalPriceAsOf.EFFECTIVE_DATE);
        assertThat(result.priceAsOf().fromDefault()).isTrue();
        assertThat(result.priceAsOfDate()).isEqualTo(EFFECTIVE);
        assertThat(result.priceBookVersionId()).isEqualTo("pb-52");
        assertThat(result.listUnitAtPriceAsOf()).isEqualByComparingTo("52.0000");
        assertThat(result.extendedAmount()).isEqualByComparingTo("106828.80");
    }

    @Test
    @DisplayName("ADR D-03 ACTION_DATE LIST_LESS uses the pre-change list: 50 × 0.80 × 1.07 = 42.8000")
    void listLessOnActionDateUsesTheLeadTimeBook() {
        RenewalUpliftResult result = resolver.resolve(listLessRequest(
                "40.0000", "50.0000", SCENARIO_PINS, null,
                accountListLess("acct-llcd", "7"),
                new RenewalUpliftRung(RenewalUpliftRungKind.LINE, "line-asof",
                        null, null, null, null, null, null, null, null,
                        RenewalPriceAsOf.ACTION_DATE, null)));

        assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertUnit(result.unitPrice(), "42.8000");
        assertThat(result.priceAsOf().value()).isEqualTo(RenewalPriceAsOf.ACTION_DATE);
        assertThat(result.priceAsOfDate()).isEqualTo(ACTION);
        assertThat(result.priceBookVersionId()).isEqualTo("pb-50");
        assertThat(result.listUnitAtPriceAsOf()).isEqualByComparingTo("50.0000");
    }

    @Test
    @DisplayName("LIST_LESS fails closed when prior list is missing, zero, or the current list pin is absent")
    void listLessFailsClosedWithoutPriorListOrCurrentList() {
        RenewalUpliftResult missingPrior = resolver.resolve(listLessRequest(
                "40.0000", null, SCENARIO_PINS, null, accountListLess("acct-llcd", "7")));
        assertThat(missingPrior.resolution()).isEqualTo(RenewalUpliftResolution.UNRESOLVED_BASIS);
        assertThat(missingPrior.unitPrice()).isNull();

        RenewalUpliftResult zeroPrior = resolver.resolve(listLessRequest(
                "40.0000", "0", SCENARIO_PINS, null, accountListLess("acct-llcd", "7")));
        assertThat(zeroPrior.resolution()).isEqualTo(RenewalUpliftResolution.UNRESOLVED_BASIS);
        assertThat(zeroPrior.unitPrice()).isNull();

        RenewalPriceAsOfPins noList = new RenewalPriceAsOfPins(
                ACTION, "pb-50", new BigDecimal("50.0000"),
                EFFECTIVE, "pb-52", null,
                LINE_START, "pb-dec", new BigDecimal("60.0000"));
        RenewalUpliftResult missingList = resolver.resolve(listLessRequest(
                "40.0000", "50.0000", noList, null, accountListLess("acct-llcd", "7")));
        assertThat(missingList.resolution()).isEqualTo(RenewalUpliftResolution.UNRESOLVED_BASIS);
        assertThat(missingList.unitPrice()).isNull();
    }

    @Test
    @DisplayName("ADR D-01: exit net above prior list contributes a zero discount, so LIST_LESS equals current list")
    void listLessWithNetAbovePriorListEqualsCurrentList() {
        RenewalUpliftResult result = resolver.resolve(listLessRequest(
                "55.0000", "50.0000", SCENARIO_PINS, null, accountListLess("acct-llcd", "7")));

        assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertThat(result.basisAmount()).isEqualByComparingTo("52.0000");
        assertUnit(result.unitPrice(), "55.6400");
    }

    @Test
    @DisplayName("ADR D-02: LIST_LESS still binds maxIncreasePct to the exit net, not to the list basis")
    void listLessCapBindsToExitNet() {
        RenewalUpliftResult result = resolver.resolve(listLessRequest(
                "40.0000", "50.0000", SCENARIO_PINS, null,
                accountListLess("acct-llcd", "7"),
                new RenewalUpliftRung(RenewalUpliftRungKind.CLAUSE, "clause-cap-5",
                        null, null, null, new BigDecimal("5"), null, null, null, null, null, null)));

        assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertUnit(result.unitPrice(), "42.0000");
        assertThat(result.capApplied()).isNotNull();
        assertThat(result.capApplied().normalized()).isEqualByComparingTo("42.0000");
        assertThat(result.maxIncreasePct().rung()).isEqualTo(RenewalUpliftRungKind.CLAUSE);
    }

    @Test
    @DisplayName("Unset basis defaults to CONTRACTED_NET; unset price-as-of defaults to EFFECTIVE_DATE")
    void defaultsRemainExitNetAndEffectiveDate() {
        RenewalUpliftResult result = resolver.resolve(new RenewalUpliftRequest(
                "USD", new BigDecimal("40.0000"), new BigDecimal("200"), 12, SCENARIO_PINS,
                List.of(new RenewalUpliftRung(RenewalUpliftRungKind.ACCOUNT, "acct-uplift-7",
                        RenewalUpliftMode.UPLIFT_PCT, null, new BigDecimal("7"),
                        null, null, null, null, null, null, null))));

        assertThat(result.basis().value()).isEqualTo(RenewalUpliftBasis.CONTRACTED_NET);
        assertThat(result.basis().fromDefault()).isTrue();
        assertThat(result.priceAsOf().value()).isEqualTo(RenewalPriceAsOf.EFFECTIVE_DATE);
        assertThat(result.priceAsOf().fromDefault()).isTrue();
        assertUnit(result.unitPrice(), "42.8000");
    }

    @Test
    @DisplayName("Replaying the same T04 request returns 105.0000 again and does not compound the uplift")
    void identicalReplayDoesNotApplyTheUpliftTwice() throws Exception {
        RenewalUpliftRequest request = t04Request(new BigDecimal("100.0000"), false, APRIL_1);
        RenewalUpliftResult first = resolver.resolve(request);
        RenewalUpliftResult replay = resolver.resolve(request);

        assertUnit(first.unitPrice(), "105.0000");
        assertUnit(replay.unitPrice(), "105.0000");
        assertThat(replay.unitPrice()).isEqualByComparingTo(first.unitPrice());
        assertThat(replay.capApplied().normalized()).isEqualByComparingTo("105.0000");

        String body = t04Json("100.0000", false, "2027-04-01");
        mvc.perform(post(RenewalResolveController.PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resolution.unitPrice").value(105.0));
        mvc.perform(post(RenewalResolveController.PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resolution.unitPrice").value(105.0))
                .andExpect(jsonPath("$.data.resolution.upliftAlreadyApplied").value(false));
    }

    @Test
    @DisplayName("Reprocessing after the first uplift holds the priced unit when upliftAlreadyApplied is set")
    void reprocessingWithAlreadyAppliedHoldsTheFirstUplift() throws Exception {
        RenewalUpliftResult first = resolver.resolve(t04Request(new BigDecimal("100.0000"), false, APRIL_1));
        assertUnit(first.unitPrice(), "105.0000");

        RenewalUpliftResult replayed = resolver.resolve(
                t04Request(first.unitPrice(), true, APRIL_1.plusDays(1)));
        assertThat(replayed.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
        assertUnit(replayed.unitPrice(), "105.0000");
        assertThat(replayed.upliftAlreadyApplied()).isTrue();
        assertThat(replayed.capApplied()).isNull();

        mvc.perform(post(RenewalResolveController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(t04Json("105.0000", true, "2027-04-02")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resolution.unitPrice").value(105.0))
                .andExpect(jsonPath("$.data.resolution.upliftAlreadyApplied").value(true));
    }

    @Test
    @DisplayName("LIST_LESS replay with upliftAlreadyApplied holds the first priced unit")
    void listLessReplayHoldsTheFirstUplift() {
        RenewalUpliftResult first = resolver.resolve(listLessRequest(
                "40.0000", "50.0000", SCENARIO_PINS, false, accountListLess("acct-llcd", "7")));
        assertUnit(first.unitPrice(), "44.5120");

        RenewalUpliftResult replayed = resolver.resolve(listLessRequest(
                first.unitPrice().toPlainString(), "50.0000", SCENARIO_PINS, true,
                accountListLess("acct-llcd", "7")));
        assertUnit(replayed.unitPrice(), "44.5120");
        assertThat(replayed.upliftAlreadyApplied()).isTrue();
    }

    @Test
    @DisplayName("Price lock ending March 31 still holds on replay; April 1 applies the capped uplift once")
    void lockReplayThenOnceOnlyUpliftAfterExpiry() {
        List<RenewalUpliftRung> rungs = t04Rungs();
        RenewalUpliftResult locked = resolver.resolve(new RenewalUpliftRequest(
                "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 12, T04_PINS, rungs,
                null, null, null, null, MARCH_31, false, null));
        RenewalUpliftResult lockedReplay = resolver.resolve(new RenewalUpliftRequest(
                "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 12, T04_PINS, rungs,
                null, null, null, null, MARCH_31, false, null));
        assertUnit(locked.unitPrice(), "100.0000");
        assertUnit(lockedReplay.unitPrice(), "100.0000");
        assertThat(locked.priceLocked()).isTrue();

        RenewalUpliftResult first = resolver.resolve(new RenewalUpliftRequest(
                "USD", locked.unitPrice(), BigDecimal.ONE, 12, T04_PINS, rungs,
                null, null, null, null, APRIL_1, false, null));
        assertUnit(first.unitPrice(), "105.0000");

        RenewalUpliftResult after = resolver.resolve(new RenewalUpliftRequest(
                "USD", first.unitPrice(), BigDecimal.ONE, 12, T04_PINS, rungs,
                null, null, null, null, APRIL_1.plusDays(1), true, null));
        assertUnit(after.unitPrice(), "105.0000");
    }

    private static RenewalUpliftRequest listLessRequest(
            String exitNet,
            String priorList,
            RenewalPriceAsOfPins pins,
            Boolean alreadyApplied,
            RenewalUpliftRung... rungs) {
        return new RenewalUpliftRequest(
                "USD",
                new BigDecimal(exitNet),
                new BigDecimal("200"),
                12,
                pins,
                List.of(rungs),
                null, null, null, null, null,
                alreadyApplied,
                priorList == null ? null : new BigDecimal(priorList));
    }

    private static RenewalUpliftRung accountListLess(String id, String percent) {
        return new RenewalUpliftRung(
                RenewalUpliftRungKind.ACCOUNT, id,
                RenewalUpliftMode.UPLIFT_PCT, RenewalUpliftBasis.LIST_LESS_CONTRACTED_DISCOUNT,
                new BigDecimal(percent), null, null, null, null, null, null, null);
    }

    private static RenewalUpliftRequest t04Request(BigDecimal exitNet, boolean alreadyApplied, LocalDate on) {
        return new RenewalUpliftRequest(
                "USD", exitNet, BigDecimal.ONE, 12, T04_PINS, t04Rungs(),
                null, null, null, null, on, alreadyApplied, null);
    }

    private static List<RenewalUpliftRung> t04Rungs() {
        return List.of(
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
                        new BigDecimal("5"), null, null, null, null, null, null),
                new RenewalUpliftRung(
                        RenewalUpliftRungKind.ACCOUNT, "acct-same",
                        RenewalUpliftMode.SAME, null, null,
                        null, null, null, null, null, null, null));
    }

    private static String t04Json(String exitNet, boolean alreadyApplied, String on) {
        return """
                {
                  "currency": "USD",
                  "exitNet": %s,
                  "quantity": 1,
                  "termMonths": 12,
                  "effectiveOn": "%s",
                  "upliftAlreadyApplied": %s,
                  "pins": {
                    "effectiveDate": "2027-04-01",
                    "effectivePriceBookVersionId": "pb-eff-v1",
                    "effectiveListUnit": 120.0000
                  },
                  "rungs": [
                    {"kind": "CLAUSE", "sourceId": "clause-lock", "mode": "UPLIFT_PCT", "priceLockUntil": "2027-03-31"},
                    {"kind": "LINE", "sourceId": "line-7", "upliftPercentPoints": 7},
                    {"kind": "AGREEMENT", "sourceId": "agr-cap-5", "maxIncreasePct": 5},
                    {"kind": "ACCOUNT", "sourceId": "acct-same", "mode": "SAME"}
                  ]
                }
                """.formatted(exitNet, on, alreadyApplied);
    }

    private static void assertUnit(BigDecimal actual, String expected) {
        assertThat(actual).isEqualByComparingTo(expected);
        assertThat(actual.scale()).isEqualTo(4);
    }
}
