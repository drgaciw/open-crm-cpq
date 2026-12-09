package com.opencrm.pricing.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1033 ([Pricing F7] Single Renewal Merger ADR D-04): shipped-behavior acceptance regression tests
 * covering AC-RN-1 through AC-RN-5 on {@link RenewalUpliftResolver}, {@link RenewalResolveService},
 * and {@link RenewalResolveController} (preserving OD-W03-2 vs D-04 as NEEDS_OWNER in CAM).
 */
@Tag("unit")
@DisplayName("DRG-1033: Single Renewal Merger ADR D-04 AC-RN-1..5")
class RenewalUpliftResolverAcceptanceCriteriaTest {

    private static final RenewalPriceAsOfPins PINS = new RenewalPriceAsOfPins(
            LocalDate.of(2026, 11, 1), "pb-action-v1", new BigDecimal("150.0000"),
            LocalDate.of(2027, 1, 1), "pb-eff-v1", new BigDecimal("160.0000"),
            LocalDate.of(2027, 1, 1), "pb-start-v1", new BigDecimal("160.0000"));

    private final RenewalUpliftResolver resolver = new RenewalUpliftResolver();
    private RenewalResolveService resolveService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        resolveService = RenewalResolveService.withoutPriceBookClient();
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new RenewalResolveController(resolveService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new RenewalResolveRequestConverter(), new JacksonJsonHttpMessageConverter())
                .addFilters(new RenewalResolveBodyLimitFilter())
                .build();
    }

    @Nested
    @DisplayName("AC-RN-1: Per-field 5-rung merge and FieldSource attribution")
    class AcRn1PerFieldMerge {

        @Test
        @DisplayName("CLAUSE mode=UPLIFT_PCT + LINE percent=7 + AGREEMENT percent=4/cap=10 + ACCOUNT mode=SAME -> 107.0000 with exact field sources")
        void perFieldMergeAcrossClauseLineAgreementAccount() {
            RenewalUpliftRequest request = new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.CLAUSE, "clause-1",
                                    RenewalUpliftMode.UPLIFT_PCT, null, null,
                                    null, null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.LINE, "line-1",
                                    null, null, new BigDecimal("7"),
                                    null, null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.AGREEMENT, "agr-1",
                                    null, null, new BigDecimal("4"),
                                    new BigDecimal("10"), null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.ACCOUNT, "acct-1",
                                    RenewalUpliftMode.SAME, null, null,
                                    null, null, null, null, null, null, null)));

            RenewalUpliftResult result = resolver.resolve(request);

            assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(result.mode()).isEqualTo(
                    new FieldSource<>(RenewalUpliftMode.UPLIFT_PCT, RenewalUpliftRungKind.CLAUSE, "clause-1"));
            assertThat(result.percentPoints().rung()).isEqualTo(RenewalUpliftRungKind.LINE);
            assertThat(result.percentPoints().sourceId()).isEqualTo("line-1");
            assertThat(result.percentPoints().value()).isEqualByComparingTo("7");
            assertThat(result.maxIncreasePct().rung()).isEqualTo(RenewalUpliftRungKind.AGREEMENT);
            assertThat(result.maxIncreasePct().sourceId()).isEqualTo("agr-1");
            assertThat(result.maxIncreasePct().value()).isEqualByComparingTo("10");
            assertThat(result.unitPrice()).isEqualByComparingTo("107.0000");
            assertThat(result.unitPrice().scale()).isEqualTo(4);
            assertThat(result.capBound().normalized()).isEqualByComparingTo("110.0000");
            assertThat(result.capApplied()).isNull();
            assertThat(result.clauseId()).isEqualTo("clause-1");
            assertThat(result.appliedRuleOrPolicyId()).isEqualTo("line-1");
            assertThat(result.rulesSuppliedPercent()).isFalse();
        }
    }

    @Nested
    @DisplayName("AC-RN-2: Fail-closed UNRESOLVED_RENEWAL_MODE when no rung supplies mode")
    class AcRn2UnresolvedRenewalMode {

        @Test
        @DisplayName("No mode at CLAUSE/LINE/AGREEMENT/ACCOUNT (even if RULES supplies mode & percent) -> UNRESOLVED_RENEWAL_MODE (422 on HTTP)")
        void noModeFailsClosedWithUnresolvedRenewalMode() throws Exception {
            RenewalUpliftRequest request = new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.LINE, "line-1",
                                    null, null, new BigDecimal("5"),
                                    null, null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.RULES, "rule-1",
                                    RenewalUpliftMode.UPLIFT_PCT, null, new BigDecimal("7"),
                                    null, null, null, null, null, null, null)));

            RenewalUpliftResult result = resolver.resolve(request);
            assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.UNRESOLVED_RENEWAL_MODE);
            assertThat(result.mode()).isNull();
            assertThat(result.unitPrice()).isNull();
            assertThat(result.appliedRuleOrPolicyId()).isNull();

            assertThatThrownBy(() -> resolveService.resolve(new RenewalResolveRequest(
                    "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 12, PINS,
                    List.of(new RenewalResolveRung(
                            RenewalUpliftRungKind.LINE, "line-1", null, null, new BigDecimal("5"),
                            null, null, null, null, null, null, null)))))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                    });

            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-01-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "LINE", "sourceId": "line-1", "upliftPercentPoints": 5}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_RENEWAL_MODE"));
        }
    }

    @Nested
    @DisplayName("AC-RN-3: Fail-closed UNRESOLVED_UPLIFT when UPLIFT_PCT has no percent at any rung")
    class AcRn3UnresolvedUplift {

        @Test
        @DisplayName("UPLIFT_PCT mode with no upliftPercentPoints on any rung -> UNRESOLVED_UPLIFT (422 on HTTP)")
        void upliftPctWithoutPercentReturnsUnresolvedUplift() throws Exception {
            RenewalUpliftRequest request = new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(new RenewalUpliftRung(
                            RenewalUpliftRungKind.AGREEMENT, "agr-1",
                            RenewalUpliftMode.UPLIFT_PCT, null, null,
                            new BigDecimal("10"), null, null, null, null, null, null)));

            RenewalUpliftResult result = resolver.resolve(request);
            assertThat(result.resolution()).isEqualTo(RenewalUpliftResolution.UNRESOLVED_UPLIFT);
            assertThat(result.mode()).isEqualTo(
                    new FieldSource<>(RenewalUpliftMode.UPLIFT_PCT, RenewalUpliftRungKind.AGREEMENT, "agr-1"));
            assertThat(result.percentPoints()).isNull();
            assertThat(result.unitPrice()).isNull();

            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-01-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "AGREEMENT", "sourceId": "agr-1", "mode": "UPLIFT_PCT", "maxIncreasePct": 10}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errorCode").value("UNRESOLVED_UPLIFT"));
        }
    }

    @Nested
    @DisplayName("AC-RN-4: Lower-rung cap/floor merges per-field with higher-rung mode/percent")
    class AcRn4LowerRungCapAndFloorMerge {

        @Test
        @DisplayName("Higher rung sets mode/percent while lower AGREEMENT/ACCOUNT rung supplies cap or floor (per-field merge, no whole-record discard)")
        void lowerRungCapAndFloorMergeWithoutWholeRecordDiscard() {
            // Cap from ACCOUNT clamps higher LINE percent=12 down to 108.0000
            RenewalUpliftResult capped = resolver.resolve(new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.LINE, "line-1",
                                    RenewalUpliftMode.UPLIFT_PCT, null, new BigDecimal("12"),
                                    null, null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.ACCOUNT, "acct-cap",
                                    null, null, null,
                                    new BigDecimal("8"), null, null, null, null, null, null))));

            assertThat(capped.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(capped.mode().rung()).isEqualTo(RenewalUpliftRungKind.LINE);
            assertThat(capped.percentPoints().rung()).isEqualTo(RenewalUpliftRungKind.LINE);
            assertThat(capped.maxIncreasePct().rung()).isEqualTo(RenewalUpliftRungKind.ACCOUNT);
            assertThat(capped.maxIncreasePct().sourceId()).isEqualTo("acct-cap");
            assertThat(capped.unitPrice()).isEqualByComparingTo("108.0000");
            assertThat(capped.capApplied()).isNotNull();
            assertThat(capped.capApplied().normalized()).isEqualByComparingTo("108.0000");

            // Floor from AGREEMENT lifts higher CLAUSE percent=2 up to 105.0000
            RenewalUpliftResult floored = resolver.resolve(new RenewalUpliftRequest(
                    "USD",
                    new BigDecimal("100.0000"),
                    BigDecimal.ONE,
                    12,
                    PINS,
                    List.of(
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.CLAUSE, "clause-1",
                                    RenewalUpliftMode.UPLIFT_PCT, null, new BigDecimal("2"),
                                    null, null, null, null, null, null, null),
                            new RenewalUpliftRung(
                                    RenewalUpliftRungKind.AGREEMENT, "agr-floor",
                                    null, null, null,
                                    null, null, null, new BigDecimal("5"), null, null, null))));

            assertThat(floored.resolution()).isEqualTo(RenewalUpliftResolution.PRICED);
            assertThat(floored.mode().rung()).isEqualTo(RenewalUpliftRungKind.CLAUSE);
            assertThat(floored.minIncreasePct().rung()).isEqualTo(RenewalUpliftRungKind.AGREEMENT);
            assertThat(floored.minIncreasePct().sourceId()).isEqualTo("agr-floor");
            assertThat(floored.unitPrice()).isEqualByComparingTo("105.0000");
            assertThat(floored.floorApplied()).isNotNull();
            assertThat(floored.floorApplied().normalized()).isEqualByComparingTo("105.0000");
        }
    }

    @Nested
    @DisplayName("AC-RN-5: CLAUSE beats LINE and RULES is percent-only fallback on POST /internal/v1/pricing/renewals/resolve")
    class AcRn5ClausePrecedenceAndRulesFallback {

        @Test
        @DisplayName("CLAUSE beats LINE and RULES supplies percent-only fallback (never mode/cap/floor) via HTTP endpoint")
        void clauseBeatsLineAndRulesActsAsPercentOnlyFallback() throws Exception {
            // 1. CLAUSE beats LINE for mode, percent, and cap on POST /internal/v1/pricing/renewals/resolve
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-01-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-top", "mode": "UPLIFT_PCT", "upliftPercentPoints": 6, "maxIncreasePct": 8},
                                        {"kind": "LINE", "sourceId": "line-lower", "mode": "SAME", "upliftPercentPoints": 15, "maxIncreasePct": 20},
                                        {"kind": "RULES", "sourceId": "rule-9", "upliftPercentPoints": 12}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.preview").value(true))
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                    .andExpect(jsonPath("$.data.resolution.mode.rung").value("CLAUSE"))
                    .andExpect(jsonPath("$.data.resolution.percentPoints.rung").value("CLAUSE"))
                    .andExpect(jsonPath("$.data.resolution.percentPoints.value").value(6))
                    .andExpect(jsonPath("$.data.resolution.maxIncreasePct.rung").value("CLAUSE"))
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(106.0))
                    .andExpect(jsonPath("$.data.resolution.rulesSuppliedPercent").value(false));

            // 2. RULES acts strictly as percent-only fallback: supplies percent & retentionMarker,
            // while any cap/floor/basis/priceAsOf placed on RULES is ignored.
            mvc.perform(post(RenewalResolveController.PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "currency": "USD",
                                      "exitNet": 100.0000,
                                      "quantity": 1,
                                      "termMonths": 12,
                                      "pins": {
                                        "effectiveDate": "2027-01-01",
                                        "effectivePriceBookVersionId": "pb-eff-v1"
                                      },
                                      "rungs": [
                                        {"kind": "CLAUSE", "sourceId": "clause-mode", "mode": "UPLIFT_PCT"},
                                        {
                                          "kind": "RULES",
                                          "sourceId": "rule-fallback-1",
                                          "upliftPercentPoints": 9,
                                          "maxIncreasePct": 5,
                                          "minIncreasePct": 15,
                                          "retentionMarker": "RET-RULE-1"
                                        }
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.resolution.resolution").value("PRICED"))
                    .andExpect(jsonPath("$.data.resolution.mode.rung").value("CLAUSE"))
                    .andExpect(jsonPath("$.data.resolution.percentPoints.rung").value("RULES"))
                    .andExpect(jsonPath("$.data.resolution.percentPoints.sourceId").value("rule-fallback-1"))
                    .andExpect(jsonPath("$.data.resolution.maxIncreasePct").doesNotExist())
                    .andExpect(jsonPath("$.data.resolution.minIncreasePct").doesNotExist())
                    .andExpect(jsonPath("$.data.resolution.unitPrice").value(109.0))
                    .andExpect(jsonPath("$.data.resolution.rulesSuppliedPercent").value(true))
                    .andExpect(jsonPath("$.data.resolution.explanationCode").value("RENEWAL_UPLIFT_POLICY"))
                    .andExpect(jsonPath("$.data.resolution.appliedRuleOrPolicyId").value("rule-fallback-1"))
                    .andExpect(jsonPath("$.data.resolution.retentionMarker").value("RET-RULE-1"));
        }
    }
}
