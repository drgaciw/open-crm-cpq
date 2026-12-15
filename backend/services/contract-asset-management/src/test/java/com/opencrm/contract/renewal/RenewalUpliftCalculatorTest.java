package com.opencrm.contract.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.RenewalPolicyRecord;
import com.opencrm.contract.domain.documents.RenewalPolicyScopeKind;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-462 / BC-09 deterministic uplift tests covering Accepted {@code adr-renewal-uplift-basis-and-precedence.md}
 * (D-01, D-02, D-04, D-05) and {@code DEC-006 OD-W03-2} Option A.
 */
@Tag("unit")
class RenewalUpliftCalculatorTest {

    private final RenewalUpliftCalculator calculator =
            new RenewalUpliftCalculator(FakePricingResolveHttpServer.client(false));

    @Test
    void missingPolicyFailsClosedWithUnresolvedRenewalMode() {
        assertThatThrownBy(() -> calculator.calculateForArr(
                new BigDecimal("96000.005"), null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                });
    }

    @Test
    void enforcesPrecedenceLineOverAgreementOverAccount() {
        UUID accountId = UUID.randomUUID();
        UUID agreementId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();

        RenewalPolicyRecord account = policy(accountId, RenewalPolicyScopeKind.ACCOUNT, 1, "UPLIFT_PCT", "7.0000", null, null, null, null);
        RenewalPolicyRecord agreement = policy(agreementId, RenewalPolicyScopeKind.AGREEMENT, 2, "UPLIFT_PCT", "5.0000", null, null, null, null);
        RenewalPolicyRecord lineSame = policy(lineId, RenewalPolicyScopeKind.LINE, 3, "SAME", null, null, null, null, null);

        // Account only: 40.0000 * 1.07 = 42.8000; 200 seats * 12 months = 102,720.00 (ADR worked example)
        RenewalUpliftDecision accountDecision = calculator.calculateForUnit(
                new BigDecimal("40.0000"), new BigDecimal("200"), 12, null, null, account);
        assertThat(accountDecision.priorArr()).isEqualByComparingTo("96000.00");
        assertThat(accountDecision.resolvedUnitPrice()).isEqualByComparingTo("42.8000");
        assertThat(accountDecision.upliftedArr()).isEqualByComparingTo("102720.00");
        assertThat(accountDecision.upliftPrecedenceLevel()).isEqualTo("ACCOUNT");
        assertThat(accountDecision.renewalPolicyId()).isEqualTo(accountId);
        assertThat(accountDecision.renewalPolicyVersion()).isEqualTo(1);

        // Agreement beats account: 40.0000 * 1.05 = 42.0000 -> 100,800.00
        RenewalUpliftDecision agreementDecision = calculator.calculateForUnit(
                new BigDecimal("40.0000"), new BigDecimal("200"), 12, null, agreement, account);
        assertThat(agreementDecision.resolvedUnitPrice()).isEqualByComparingTo("42.0000");
        assertThat(agreementDecision.upliftedArr()).isEqualByComparingTo("100800.00");
        assertThat(agreementDecision.upliftPrecedenceLevel()).isEqualTo("AGREEMENT");
        assertThat(agreementDecision.renewalPolicyId()).isEqualTo(agreementId);
        assertThat(agreementDecision.renewalPolicyVersion()).isEqualTo(2);

        // Line SAME beats agreement and account
        RenewalUpliftDecision lineDecision = calculator.calculateForUnit(
                new BigDecimal("40.0000"), new BigDecimal("200"), 12, lineSame, agreement, account);
        assertThat(lineDecision.resolvedUnitPrice()).isEqualByComparingTo("40.0000");
        assertThat(lineDecision.upliftedArr()).isEqualByComparingTo("96000.00");
        assertThat(lineDecision.upliftMode()).isEqualTo("SAME");
        assertThat(lineDecision.upliftPercentPoints()).isEqualByComparingTo("0.0000");
        assertThat(lineDecision.upliftPrecedenceLevel()).isEqualTo("LINE");
        assertThat(lineDecision.renewalPolicyId()).isEqualTo(lineId);
        assertThat(lineDecision.renewalPolicyVersion()).isEqualTo(3);
    }

    @Test
    void appliesCapClampingAndSparseConstraintFallthrough() {
        RenewalPolicyRecord agreement = policy(UUID.randomUUID(), RenewalPolicyScopeKind.AGREEMENT, 1,
                "UPLIFT_PCT", "7.0000", null, null, null, null);
        RenewalPolicyRecord accountWithCap = policy(UUID.randomUUID(), RenewalPolicyScopeKind.ACCOUNT, 1,
                "UPLIFT_PCT", "8.0000", "5.0000", null, null, null);

        RenewalUpliftDecision decision = calculator.calculateForUnit(
                new BigDecimal("40.0000"), new BigDecimal("200"), 12, null, agreement, accountWithCap);

        assertThat(decision.resolvedUnitPrice()).isEqualByComparingTo("42.0000");
        assertThat(decision.upliftedArr()).isEqualByComparingTo("100800.00");
        assertThat(decision.capApplied()).isTrue();
        assertThat(decision.floorApplied()).isFalse();
        assertThat(decision.upliftPrecedenceLevel()).isEqualTo("AGREEMENT");
    }

    @Test
    void appliesFloorClampingFromMinIncreasePctAndMinUnitAmount() {
        RenewalPolicyRecord minPctPolicy = policy(UUID.randomUUID(), RenewalPolicyScopeKind.AGREEMENT, 1,
                "UPLIFT_PCT", "2.0000", null, "5.0000", null, true);

        RenewalUpliftDecision pctFloored = calculator.calculateForUnit(
                new BigDecimal("40.0000"), new BigDecimal("200"), 12, null, minPctPolicy, null);
        assertThat(pctFloored.resolvedUnitPrice()).isEqualByComparingTo("42.0000");
        assertThat(pctFloored.upliftedArr()).isEqualByComparingTo("100800.00");
        assertThat(pctFloored.floorApplied()).isTrue();
        assertThat(pctFloored.capApplied()).isFalse();

        RenewalPolicyRecord minUnitPolicy = policy(UUID.randomUUID(), RenewalPolicyScopeKind.ACCOUNT, 1,
                "UPLIFT_PCT", "2.0000", null, null, "43.5000", true);
        RenewalUpliftDecision unitFloored = calculator.calculateForUnit(
                new BigDecimal("40.0000"), new BigDecimal("200"), 12, null, null, minUnitPolicy);
        assertThat(unitFloored.resolvedUnitPrice()).isEqualByComparingTo("43.5000");
        assertThat(unitFloored.upliftedArr()).isEqualByComparingTo("104400.00");
        assertThat(unitFloored.floorApplied()).isTrue();
    }

    @Test
    void rejectsExactAdrD02Scale4BoundaryPriceProtectionConflict() {
        // ADR D-02 boundary case: exit net 40.0000 with 3.3333% -> exact 41.33332
        // Cap normalizes FLOOR -> 41.3333; Floor normalizes CEILING -> 41.3334 -> PRICE_PROTECTION_CONFLICT
        RenewalPolicyRecord conflicting = policy(UUID.randomUUID(), RenewalPolicyScopeKind.AGREEMENT, 1,
                "UPLIFT_PCT", "3.3333", "3.3333", "3.3333", null, true);

        assertThatThrownBy(() -> calculator.calculateForUnit(
                new BigDecimal("40.0000"), new BigDecimal("100"), 12, null, conflicting, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("PRICE_PROTECTION_CONFLICT");
                });
    }

    @Test
    void rejectsSameModeWhenExitNetFallsBelowFloor() {
        RenewalPolicyRecord sameWithFloor = policy(UUID.randomUUID(), RenewalPolicyScopeKind.LINE, 1,
                "SAME", null, null, "5.0000", null, true);

        assertThatThrownBy(() -> calculator.calculateForUnit(
                new BigDecimal("40.0000"), BigDecimal.ONE, 1, sameWithFloor, null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("PRICE_PROTECTION_CONFLICT");
                });
    }

    @Test
    void rejectsUpliftPctWhenPercentIsMissingAcrossAllRungs() {
        RenewalPolicyRecord missingPct = policy(UUID.randomUUID(), RenewalPolicyScopeKind.ACCOUNT, 1,
                "UPLIFT_PCT", null, null, null, null, true);

        assertThatThrownBy(() -> calculator.calculateForArr(new BigDecimal("10000.00"), null, null, missingPct))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("UNRESOLVED_UPLIFT");
                });
    }

    @Test
    void roundsUnitHalfUpAtScale4AndArrHalfUpAtScale2() {
        // 33.3333 * 1.05 = 34.999965 -> HALF_UP scale 4 = 35.0000; 10.005 * 1.01 = 10.10505 -> 10.1051
        RenewalPolicyRecord pct1 = policy(UUID.randomUUID(), RenewalPolicyScopeKind.ACCOUNT, 1,
                "UPLIFT_PCT", "1.0000", null, null, null, true);

        RenewalUpliftDecision decision = calculator.calculateForUnit(
                new BigDecimal("10.0050"), new BigDecimal("1"), 1, null, null, pct1);

        assertThat(decision.resolvedUnitPrice()).isEqualByComparingTo("10.1051");
        assertThat(decision.resolvedUnitPrice().scale()).isEqualTo(4);
        assertThat(decision.upliftedArr()).isEqualByComparingTo("10.11");
        assertThat(decision.upliftedArr().scale()).isEqualTo(2);
    }

    @Test
    void selectsHighestEffectiveActivePolicyVersionForDate() {
        LocalDate on = LocalDate.of(2027, 1, 1);
        RenewalPolicyRecord v1 = policy(UUID.randomUUID(), RenewalPolicyScopeKind.ACCOUNT, 1, "UPLIFT_PCT", "3.0000", null, null, null, null);
        v1.setEffectiveFrom(LocalDate.of(2026, 1, 1));
        v1.setEffectiveTo(LocalDate.of(2027, 12, 31));

        RenewalPolicyRecord v2 = policy(UUID.randomUUID(), RenewalPolicyScopeKind.ACCOUNT, 2, "UPLIFT_PCT", "6.0000", null, null, null, null);
        v2.setEffectiveFrom(LocalDate.of(2026, 6, 1));
        v2.setEffectiveTo(LocalDate.of(2027, 12, 31));

        RenewalPolicyRecord futureV3 = policy(UUID.randomUUID(), RenewalPolicyScopeKind.ACCOUNT, 3, "UPLIFT_PCT", "9.0000", null, null, null, null);
        futureV3.setEffectiveFrom(LocalDate.of(2028, 1, 1));

        assertThat(calculator.selectEffectivePolicy(List.of(v1, v2, futureV3), on))
                .isPresent()
                .get()
                .extracting(renewalPolicyRecord -> renewalPolicyRecord.getPolicyVersion())
                .isEqualTo(2);
    }

    @Test
    void t04FiveRungPrecedenceResolvesPerFieldSourcesClauseModeLinePercentAgreementCapOverAccountSame() {
        // T04: CLAUSE mode UPLIFT_PCT, LINE uplift 7%, AGREEMENT cap 5%, ACCOUNT SAME on $100.0000 -> $105.0000
        RenewalPolicyRung clause = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .sourceId(UUID.randomUUID()).policyVersion(1)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .build();
        RenewalPolicyRung line = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_LINE)
                .sourceId(UUID.randomUUID()).policyVersion(1)
                .upliftPercentPoints(new BigDecimal("7.0000"))
                .build();
        RenewalPolicyRung agreement = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_AGREEMENT)
                .sourceId(UUID.randomUUID()).policyVersion(1)
                .maxIncreasePct(new BigDecimal("5.0000"))
                .build();
        RenewalPolicyRung account = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT)
                .sourceId(UUID.randomUUID()).policyVersion(1)
                .mode(RenewalUpliftCalculator.MODE_SAME)
                .build();

        RenewalUpliftDecision decision = calculator.resolveFiveRung(
                new BigDecimal("100.0000"),
                BigDecimal.ONE,
                1,
                LocalDate.of(2027, 4, 1),
                clause, line, agreement, account, null);

        assertThat(decision.resolvedUnitPrice()).isEqualByComparingTo("105.0000");
        assertThat(decision.upliftedArr()).isEqualByComparingTo("105.00");
        assertThat(decision.upliftMode()).isEqualTo("UPLIFT_PCT");
        assertThat(decision.upliftBasis()).isEqualTo("CONTRACTED_NET");
        assertThat(decision.priceAsOf()).isEqualTo("EFFECTIVE_DATE");
        assertThat(decision.capApplied()).isTrue();
        assertThat(decision.floorApplied()).isFalse();
        assertThat(decision.modeSource()).isEqualTo("CLAUSE");
        assertThat(decision.upliftPctSource()).isEqualTo("LINE");
        assertThat(decision.capSource()).isEqualTo("AGREEMENT");
        assertThat(decision.normalizedCap()).isEqualByComparingTo("105.0000");
        assertThat(decision.startFromScratch()).isFalse();
    }

    @Test
    void t04RulesRungSuppliesUpliftPercentOnlyAndNeverModeOrBounds() {
        RenewalPolicyRung agreement = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_AGREEMENT)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .build();
        RenewalPolicyRung rules = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_RULES)
                .mode(RenewalUpliftCalculator.MODE_SAME) // MUST be ignored
                .upliftPercentPoints(new BigDecimal("6.0000"))
                .maxIncreasePct(new BigDecimal("2.0000")) // MUST be ignored
                .build();

        RenewalUpliftDecision decision = calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, null, agreement, null, rules);

        assertThat(decision.resolvedUnitPrice()).isEqualByComparingTo("106.0000");
        assertThat(decision.modeSource()).isEqualTo("AGREEMENT");
        assertThat(decision.upliftPctSource()).isEqualTo("RULES");
        assertThat(decision.capSource()).isNull();
        assertThat(decision.capApplied()).isFalse();
    }

    @Test
    void t05MissingModeOrMissingPercentFailsClosedExplicitSameValidAndOutOfBoundsOverrideFails() {
        // 1. Missing mode across CLAUSE/LINE/AGREEMENT/ACCOUNT fails UNRESOLVED_RENEWAL_MODE even if RULES has mode & pct
        RenewalPolicyRung rulesOnly = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_RULES)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .upliftPercentPoints(new BigDecimal("5.0000"))
                .build();
        assertThatThrownBy(() -> calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, null, null, null, rulesOnly))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                });

        // 2. Missing required percentage for UPLIFT_PCT fails UNRESOLVED_UPLIFT
        RenewalPolicyRung modeOnly = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .build();
        assertThatThrownBy(() -> calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                modeOnly, null, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_UPLIFT");
                });

        // 3. Explicit SAME is valid
        RenewalPolicyRung explicitSame = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT)
                .mode(RenewalUpliftCalculator.MODE_SAME)
                .build();
        RenewalUpliftDecision sameDecision = calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, null, null, explicitSame, null);
        assertThat(sameDecision.resolvedUnitPrice()).isEqualByComparingTo("100.0000");
        assertThat(sameDecision.upliftMode()).isEqualTo("SAME");
        assertThat(sameDecision.modeSource()).isEqualTo("ACCOUNT");

        // 4. Override outside protection bounds fails cleanly with PRICE_PROTECTION_CONFLICT
        RenewalPolicyRung overrideAboveCap = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_LINE)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .overrideUnitAmount(new BigDecimal("112.0000"))
                .build();
        RenewalPolicyRung agreementCap = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_AGREEMENT)
                .maxIncreasePct(new BigDecimal("5.0000"))
                .build();
        assertThatThrownBy(() -> calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, overrideAboveCap, agreementCap, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICE_PROTECTION_CONFLICT");
                });
    }

    @Test
    void t06PriceLockEndingMarch31AllowsChangeOnApril1AndAppliesFirstRenewalUpliftExactlyOnce() {
        RenewalPolicyRung clauseLock = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .upliftPercentPoints(new BigDecimal("5.0000"))
                .priceLockUntil(LocalDate.of(2027, 3, 31))
                .build();

        // On March 31 (inclusive lock end), price remains locked at $100.0000
        RenewalUpliftDecision onMarch31 = calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 3, 31),
                clauseLock, null, null, null, null, false);
        assertThat(onMarch31.resolvedUnitPrice()).isEqualByComparingTo("100.0000");
        assertThat(onMarch31.upliftPercentPoints()).isEqualByComparingTo("0.0000");

        // On April 1 (day after lock ends), 5% uplift applies -> $105.0000
        RenewalUpliftDecision onApril1First = calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                clauseLock, null, null, null, null, false);
        assertThat(onApril1First.resolvedUnitPrice()).isEqualByComparingTo("105.0000");
        assertThat(onApril1First.upliftPercentPoints()).isEqualByComparingTo("5.0000");

        // Re-evaluating after first renewal uplift is already applied MUST NOT double-uplift ($105.0000 stays $105.0000)
        RenewalUpliftDecision onApril1Reeval = calculator.resolveFiveRung(
                onApril1First.resolvedUnitPrice(), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                clauseLock, null, null, null, null, true);
        assertThat(onApril1Reeval.resolvedUnitPrice()).isEqualByComparingTo("105.0000");
        assertThat(onApril1Reeval.upliftPercentPoints()).isEqualByComparingTo("0.0000");
    }

    @Test
    void startFromScratchRemainsStrictlyDistinctFromTermInheritingRenewals() {
        RenewalPolicyRung scratchClause = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .mode(RenewalUpliftCalculator.MODE_START_FROM_SCRATCH)
                .build();
        RenewalPolicyRung accountUplift = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .upliftPercentPoints(new BigDecimal("8.0000"))
                .build();

        RenewalUpliftDecision decision = calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                scratchClause, null, null, accountUplift, null);

        assertThat(decision.startFromScratch()).isTrue();
        assertThat(decision.upliftMode()).isEqualTo("START_FROM_SCRATCH");
        assertThat(decision.modeSource()).isEqualTo("CLAUSE");
        assertThat(decision.resolvedUnitPrice()).isNull();
        assertThat(decision.upliftBasis()).isEqualTo("CURRENT_LIST");
    }

    @Test
    void undatedRequestWithLockedOrDatedRungFailsClosedUnresolvedBasis() {
        RenewalPolicyRung locked = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .upliftPercentPoints(new BigDecimal("5.0000"))
                .priceLockUntil(LocalDate.of(2027, 3, 31))
                .build();

        assertThatThrownBy(() -> calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, null,
                locked, null, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });

        RenewalPolicyRung dated = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT)
                .mode(RenewalUpliftCalculator.MODE_SAME)
                .effectiveFrom(LocalDate.of(2027, 1, 1))
                .build();

        assertThatThrownBy(() -> calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, null,
                null, null, null, dated, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });
    }

    private static RenewalPolicyRecord policy(
            UUID id,
            RenewalPolicyScopeKind kind,
            int version,
            String mode,
            String pct,
            String maxInc,
            String minInc,
            String minUnit,
            Boolean notBelowExitNet) {
        return RenewalPolicyRecord.builder()
                .id(id)
                .tenantId(UUID.randomUUID())
                .scopeKind(kind)
                .scopeRef(UUID.randomUUID())
                .policyVersion(version)
                .mode(mode)
                .upliftPercentPoints(pct == null ? null : new BigDecimal(pct))
                .maxIncreasePct(maxInc == null ? null : new BigDecimal(maxInc))
                .minIncreasePct(minInc == null ? null : new BigDecimal(minInc))
                .minUnitAmount(minUnit == null ? null : new BigDecimal(minUnit))
                .notBelowExitNet(notBelowExitNet)
                .status(RenewalPolicyRecord.STATUS_ACTIVE)
                .createdBy("test")
                .build();
    }
}
