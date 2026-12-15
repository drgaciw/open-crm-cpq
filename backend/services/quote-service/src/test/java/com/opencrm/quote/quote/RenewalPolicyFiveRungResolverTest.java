package com.opencrm.quote.quote;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.RenewalPolicyView;
import com.opencrm.quote.client.RenewalResolveClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-567: RenewalPolicyFiveRungResolver 5-rung precedence, RULES restriction, and pricing wire mapping")
class RenewalPolicyFiveRungResolverTest {

    private static final UUID CLAUSE_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID LINE_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID AGREEMENT_ID = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
    private static final UUID ACCOUNT_ID = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");
    private static final UUID RULES_V1_ID = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee1");
    private static final UUID RULES_V2_ID = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee2");

    @Test
    @DisplayName("canonical $100 scenario: CLAUSE UPLIFT_PCT + LINE 7% + AGREEMENT cap 5% + ACCOUNT SAME records 3 winning sources")
    void canonicalFiveRungScenarioRecordsThreeWinningFieldSources() {
        RenewalPolicyView clause = new RenewalPolicyView(
                CLAUSE_ID, "CLAUSE", null, 1, "UPLIFT_PCT", null, null, null, null);
        RenewalPolicyView line = new RenewalPolicyView(
                LINE_ID, "LINE", null, 1, null, null, new BigDecimal("7"), null, null);
        RenewalPolicyView agreement = new RenewalPolicyView(
                AGREEMENT_ID, "AGREEMENT", null, 1, null, null, null, null, null,
                new BigDecimal("5"), null, null, null, null, null);
        RenewalPolicyView account = new RenewalPolicyView(
                ACCOUNT_ID, "ACCOUNT", ACCOUNT_ID, 1, "SAME", null, null, null, null);

        RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolved =
                RenewalPolicyFiveRungResolver.resolve(List.of(account, agreement, line, clause));

        assertThat(resolved.mode()).isEqualTo("UPLIFT_PCT");
        assertThat(resolved.upliftPercentPoints()).isEqualByComparingTo("7");
        assertThat(resolved.maxIncreasePct()).isEqualByComparingTo("5");

        assertThat(resolved.sourceFor(RenewalPolicyFiveRungResolver.FIELD_MODE))
                .isEqualTo(new RenewalPolicyFiveRungResolver.FieldSource("CLAUSE", CLAUSE_ID, 1));
        assertThat(resolved.sourceFor(RenewalPolicyFiveRungResolver.FIELD_UPLIFT_PERCENT_POINTS))
                .isEqualTo(new RenewalPolicyFiveRungResolver.FieldSource("LINE", LINE_ID, 1));
        assertThat(resolved.sourceFor(RenewalPolicyFiveRungResolver.FIELD_MAX_INCREASE_PCT))
                .isEqualTo(new RenewalPolicyFiveRungResolver.FieldSource("AGREEMENT", AGREEMENT_ID, 1));
        assertThat(resolved.fieldSources()).containsOnlyKeys("mode", "upliftPercentPoints", "maxIncreasePct");
        assertThat(resolved.contributingPolicyIds()).containsExactlyInAnyOrder(CLAUSE_ID, LINE_ID, AGREEMENT_ID);
    }

    @Test
    @DisplayName("RULES-only mode fails closed with 422 UNRESOLVED_RENEWAL_MODE")
    void rulesCannotSupplyModeAndFailsClosed() {
        RenewalPolicyView rulesV1 = new RenewalPolicyView(
                RULES_V1_ID, "RULES", null, 1, "UPLIFT_PCT", "CONTRACTED_NET", new BigDecimal("5"), null, null);
        RenewalPolicyView rulesV2 = new RenewalPolicyView(
                RULES_V2_ID, "RULES", null, 2, "UPLIFT_PCT", "CONTRACTED_NET", new BigDecimal("7"), null, null);

        assertThatThrownBy(() -> RenewalPolicyFiveRungResolver.resolve(List.of(rulesV1, rulesV2)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(RenewalPolicyFiveRungResolver.UNRESOLVED_RENEWAL_MODE);
                });
    }

    @Test
    @DisplayName("RULES supplies upliftPercentPoints only (highest policyVersion wins) and never basis/caps/floors/notAboveList/priceAsOf")
    void rulesSuppliesOnlyUpliftPercentPointsWhenHigherRungSuppliesMode() {
        RenewalPolicyView agreement = new RenewalPolicyView(
                AGREEMENT_ID, "AGREEMENT", null, 1, "UPLIFT_PCT", null, null, null, null);
        RenewalPolicyView rulesV1 = new RenewalPolicyView(
                RULES_V1_ID, "RULES", null, 1, "SAME", "CURRENT_LIST", new BigDecimal("4"), null, null,
                new BigDecimal("3"), new BigDecimal("2"), new BigDecimal("1"), new BigDecimal("50"),
                Boolean.TRUE, "ACTION_DATE");
        RenewalPolicyView rulesV2 = new RenewalPolicyView(
                RULES_V2_ID, "RULES", null, 2, "SAME", "CURRENT_LIST", new BigDecimal("6.5"), null, null,
                new BigDecimal("5"), new BigDecimal("4"), new BigDecimal("2"), new BigDecimal("80"),
                Boolean.TRUE, "LINE_START");

        RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolved =
                RenewalPolicyFiveRungResolver.resolve(List.of(rulesV1, agreement, rulesV2));

        assertThat(resolved.mode()).isEqualTo("UPLIFT_PCT");
        assertThat(resolved.sourceFor(RenewalPolicyFiveRungResolver.FIELD_MODE).scopeKind()).isEqualTo("AGREEMENT");
        assertThat(resolved.upliftPercentPoints()).isEqualByComparingTo("6.5");
        assertThat(resolved.sourceFor(RenewalPolicyFiveRungResolver.FIELD_UPLIFT_PERCENT_POINTS))
                .isEqualTo(new RenewalPolicyFiveRungResolver.FieldSource("RULES", RULES_V2_ID, 2));

        assertThat(resolved.basis()).isNull();
        assertThat(resolved.maxIncreasePct()).isNull();
        assertThat(resolved.maxDecreasePct()).isNull();
        assertThat(resolved.minIncreasePct()).isNull();
        assertThat(resolved.minUnitAmount()).isNull();
        assertThat(resolved.notAboveList()).isNull();
        assertThat(resolved.priceAsOf()).isNull();
        assertThat(resolved.fieldSources()).containsOnlyKeys("mode", "upliftPercentPoints");
    }

    @Test
    @DisplayName("explicit SAME is valid with zero uplift; UPLIFT_PCT without rate fails closed 422 UNRESOLVED_UPLIFT")
    void explicitSameIsValidAndMissingUpliftFailsClosed() {
        RenewalPolicyView sameAccount = new RenewalPolicyView(
                ACCOUNT_ID, "ACCOUNT", ACCOUNT_ID, 1, "SAME", "CONTRACTED_NET", null, null, null);
        RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolvedSame =
                RenewalPolicyFiveRungResolver.resolve(List.of(sameAccount));
        assertThat(resolvedSame.mode()).isEqualTo("SAME");
        assertThat(RenewalPolicyFiveRungResolver.upliftFor(resolvedSame)).isEqualByComparingTo("0");

        RenewalPolicyView upliftWithoutRate = new RenewalPolicyView(
                AGREEMENT_ID, "AGREEMENT", null, 1, "UPLIFT_PCT", "CONTRACTED_NET", null, null, null);
        RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolvedMissing =
                RenewalPolicyFiveRungResolver.resolve(List.of(upliftWithoutRate));
        assertThatThrownBy(() -> RenewalPolicyFiveRungResolver.upliftFor(resolvedMissing))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(RenewalPolicyFiveRungResolver.UNRESOLVED_UPLIFT);
                });
    }

    @Test
    @DisplayName("toPricingResolveRungs deduplicates by highest policyVersion then id, orders 5 rungs, and strips non-uplift RULES fields")
    void toPricingResolveRungsDeduplicatesAndStripsRulesNonUpliftFields() {
        UUID tieLow = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID tieHigh = UUID.fromString("22222222-2222-4222-8222-222222222222");

        RenewalPolicyView clauseTieHigh = new RenewalPolicyView(
                tieHigh, "CLAUSE", null, 2, "SAME", null, null, null, null);
        RenewalPolicyView clauseTieLow = new RenewalPolicyView(
                tieLow, "CLAUSE", null, 2, "UPLIFT_PCT", null, null, null, null);
        RenewalPolicyView clauseOlder = new RenewalPolicyView(
                CLAUSE_ID, "CLAUSE", null, 1, "SAME", null, new BigDecimal("99"), null, null);
        RenewalPolicyView line = new RenewalPolicyView(
                LINE_ID, "LINE", null, 1, null, "CONTRACTED_NET", new BigDecimal("7"), null, null);
        RenewalPolicyView agreement = new RenewalPolicyView(
                AGREEMENT_ID, "AGREEMENT", null, 1, null, null, null, null, null,
                new BigDecimal("5"), null, new BigDecimal("2"), new BigDecimal("90"), Boolean.FALSE, "EFFECTIVE_DATE");
        RenewalPolicyView account = new RenewalPolicyView(
                ACCOUNT_ID, "ACCOUNT", ACCOUNT_ID, 1, "SAME", null, null, null, null);
        RenewalPolicyView rulesOld = new RenewalPolicyView(
                RULES_V1_ID, "RULES", null, 1, "SAME", "CURRENT_LIST", new BigDecimal("3"), null, null,
                new BigDecimal("4"), null, null, null, Boolean.TRUE, "ACTION_DATE");
        RenewalPolicyView rulesNew = new RenewalPolicyView(
                RULES_V2_ID, "RULES", null, 3, "UPLIFT_PCT", "CURRENT_LIST", new BigDecimal("8"), null, null,
                new BigDecimal("5"), null, new BigDecimal("1"), new BigDecimal("75"), Boolean.TRUE, "LINE_START");

        List<RenewalResolveClient.RenewalResolveRungDto> wire = RenewalPolicyFiveRungResolver.toPricingResolveRungs(
                List.of(rulesOld, account, agreement, line, clauseOlder, clauseTieHigh, clauseTieLow, rulesNew));

        assertThat(wire).hasSize(5);
        assertThat(wire).extracting(RenewalResolveClient.RenewalResolveRungDto::kind)
                .containsExactly("CLAUSE", "LINE", "AGREEMENT", "ACCOUNT", "RULES");

        // CLAUSE tie-broken by id ascending at policyVersion 2
        assertThat(wire.get(0).sourceId()).isEqualTo(tieLow.toString());
        assertThat(wire.get(0).mode()).isEqualTo("UPLIFT_PCT");

        // LINE
        assertThat(wire.get(1).sourceId()).isEqualTo(LINE_ID.toString());
        assertThat(wire.get(1).upliftPercentPoints()).isEqualByComparingTo("7");
        assertThat(wire.get(1).basis()).isEqualTo("CONTRACTED_NET");

        // AGREEMENT
        assertThat(wire.get(2).sourceId()).isEqualTo(AGREEMENT_ID.toString());
        assertThat(wire.get(2).maxIncreasePct()).isEqualByComparingTo("5");
        assertThat(wire.get(2).minIncreasePct()).isEqualByComparingTo("2");
        assertThat(wire.get(2).minUnitAmount()).isEqualByComparingTo("90");
        assertThat(wire.get(2).notAboveList()).isFalse();
        assertThat(wire.get(2).priceAsOf()).isEqualTo("EFFECTIVE_DATE");

        // ACCOUNT
        assertThat(wire.get(3).sourceId()).isEqualTo(ACCOUNT_ID.toString());
        assertThat(wire.get(3).mode()).isEqualTo("SAME");

        // RULES: v3 won, and EVERY non-uplift field was stripped
        RenewalResolveClient.RenewalResolveRungDto rulesDto = wire.get(4);
        assertThat(rulesDto.sourceId()).isEqualTo(RULES_V2_ID.toString());
        assertThat(rulesDto.upliftPercentPoints()).isEqualByComparingTo("8");
        assertThat(rulesDto.mode()).isNull();
        assertThat(rulesDto.basis()).isNull();
        assertThat(rulesDto.maxIncreasePct()).isNull();
        assertThat(rulesDto.minIncreasePct()).isNull();
        assertThat(rulesDto.minUnitAmount()).isNull();
        assertThat(rulesDto.notAboveList()).isNull();
        assertThat(rulesDto.notBelowExitNet()).isNull();
        assertThat(rulesDto.priceAsOf()).isNull();
        assertThat(rulesDto.retentionMarker()).isNull();
    }

    @Test
    @DisplayName("toPricingResolveRungs normalizes EXIT_NET to CONTRACTED_NET and maps lock, override, validity dates, and notBelowExitNet")
    void toPricingResolveRungsNormalizesExitNetAndMapsLockOverrideAndValidityDates() {
        java.time.LocalDate from = java.time.LocalDate.of(2027, 1, 1);
        java.time.LocalDate to = java.time.LocalDate.of(2027, 12, 31);
        java.time.LocalDate lock = java.time.LocalDate.of(2027, 3, 31);

        RenewalPolicyView clause = new RenewalPolicyView(
                CLAUSE_ID, "CLAUSE", null, 1, "UPLIFT_PCT", "EXIT_NET", new BigDecimal("5"),
                from, to, null, null, null, null, Boolean.FALSE, "EFFECTIVE_DATE",
                Boolean.TRUE, new BigDecimal("104.5000"), lock, "CLAUSE_LOCK");
        RenewalPolicyView lineFromMarker = new RenewalPolicyView(
                LINE_ID, "LINE", null, 1, null, "exit_net", new BigDecimal("7"),
                from, to, null, null, null, null, null, null,
                Boolean.FALSE, null, null, "overrideUnitAmount=106.2500;priceLockUntil=2027-03-31");
        RenewalPolicyView rulesWithMarker = new RenewalPolicyView(
                RULES_V1_ID, "RULES", null, 1, "SAME", "EXIT_NET", new BigDecimal("4"),
                from, to, new BigDecimal("2"), null, null, null, Boolean.TRUE, "ACTION_DATE",
                Boolean.TRUE, new BigDecimal("99.0000"), lock, "RETENTION_RULE_1");

        List<RenewalResolveClient.RenewalResolveRungDto> wire =
                RenewalPolicyFiveRungResolver.toPricingResolveRungs(List.of(clause, lineFromMarker, rulesWithMarker));

        assertThat(wire).hasSize(3);
        RenewalResolveClient.RenewalResolveRungDto clauseDto = wire.get(0);
        assertThat(clauseDto.basis()).isEqualTo("CONTRACTED_NET");
        assertThat(clauseDto.notBelowExitNet()).isTrue();
        assertThat(clauseDto.overrideUnitAmount()).isEqualByComparingTo("104.5000");
        assertThat(clauseDto.priceLockUntil()).isEqualTo(lock);
        assertThat(clauseDto.effectiveFrom()).isEqualTo(from);
        assertThat(clauseDto.effectiveTo()).isEqualTo(to);
        assertThat(clauseDto.retentionMarker()).isEqualTo("CLAUSE_LOCK");

        RenewalResolveClient.RenewalResolveRungDto lineDto = wire.get(1);
        assertThat(lineDto.basis()).isEqualTo("CONTRACTED_NET");
        assertThat(lineDto.notBelowExitNet()).isFalse();
        assertThat(lineDto.overrideUnitAmount()).isEqualByComparingTo("106.2500");
        assertThat(lineDto.priceLockUntil()).isEqualTo(lock);

        RenewalResolveClient.RenewalResolveRungDto rulesDto = wire.get(2);
        assertThat(rulesDto.upliftPercentPoints()).isEqualByComparingTo("4");
        assertThat(rulesDto.retentionMarker()).isEqualTo("RETENTION_RULE_1");
        assertThat(rulesDto.effectiveFrom()).isEqualTo(from);
        assertThat(rulesDto.effectiveTo()).isEqualTo(to);
        assertThat(rulesDto.mode()).isNull();
        assertThat(rulesDto.basis()).isNull();
        assertThat(rulesDto.overrideUnitAmount()).isNull();
        assertThat(rulesDto.priceLockUntil()).isNull();
        assertThat(rulesDto.notBelowExitNet()).isNull();
    }
}
