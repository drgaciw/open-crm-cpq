package com.opencrm.pricing.conversion;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionBasis;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionCreditType;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingRequest;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingResponse;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditEntryInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditTransferInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.QuantityRoundingMode;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenanceBasis;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingRequest;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingResponse;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PerpetualLicenceProvenance;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PolicyRungInput;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.PrecedenceRung;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.ReinstatementPolicyInput;
import com.opencrm.pricing.maintenance.MaintenancePricingService;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.ramp.migration.HybridMigrationPolicy;
import com.opencrm.pricing.ramp.migration.HybridMigrationPolicy.CreditConsumptionContext;
import com.opencrm.pricing.ramp.migration.InMemoryMigrationCreditConsumptionLedger;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DEC-048 L6-R04 shared A9 settlement acceptance suite traceable to DRG-571 (T20), DRG-573 (T21), and DRG-1026 (T22).
 */
@Tag("unit")
@DisplayName("DEC-048 L6-R04 (DRG-571, DRG-573, DRG-1026): Shared A9 Settlement Suite (T20..T22)")
class PricingA9SettlementAcceptanceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final String ACTOR = "user:pricing-ops-1";

    @Test
    @DisplayName("T20 (DRG-571): 64->80 cores @ $500 for 92/365 = $2,016.44 inside MaintenancePricingService with separated forward/arrears/reinstatement & provenance (reinstatement default OFF)")
    void t20_midTermMaintenanceProrationSeparatedChargesAndProvenanceInsideMaintenanceService() {
        MaintenancePricingService maintenanceService = new MaintenancePricingService();
        PolicyRungInput clause20Pct = new PolicyRungInput(
                PrecedenceRung.CLAUSE, "clause-m-20", new BigDecimal("20"), null, true, null);
        PerpetualLicenceProvenance provenance = new PerpetualLicenceProvenance(
                "PERP-LINE-64", "STATE-2026-Q4", "CORES");

        // 1. Mid-term expansion 64 -> 80 cores (+16 cores @ $500/core/yr = $8,000/yr) * 92/365 = $2,016.44
        MaintenancePricingRequest midTermReq = new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("64"),
                new BigDecimal("80"),
                new BigDecimal("80"),
                null,
                0,
                List.of(clause20Pct),
                92,
                365,
                BigDecimal.ZERO,
                provenance);

        MaintenancePricingResponse res = maintenanceService.evaluate(midTermReq);
        assertThat(res.unitMaintenanceAnnual()).isEqualByComparingTo("500.0000");
        assertThat(res.baseMaintenanceAnnual()).isEqualByComparingTo("40000.00");
        assertThat(res.deltaQuantity()).isEqualByComparingTo("16");
        assertThat(res.deltaAnnualMaintenance()).isEqualByComparingTo("8000.00");
        assertThat(res.forwardMaintenanceAmount()).isEqualByComparingTo("2016.44");
        assertThat(res.arrearsAmount()).isEqualByComparingTo("0.00");
        assertThat(res.reinstatementFeeAmount()).isEqualByComparingTo("0.00");
        assertThat(res.reinstatement().enabled()).isFalse();
        assertThat(res.totalDue()).isEqualByComparingTo("2016.44");
        assertThat(res.perpetualProvenance()).isEqualTo(provenance);

        // 2. Separated forward + arrears + opt-in reinstatement (while default remains OFF)
        PolicyRungInput optInReinstatement = new PolicyRungInput(
                PrecedenceRung.AGREEMENT, "agr-reinst", new BigDecimal("20"), BigDecimal.ZERO, true,
                new ReinstatementPolicyInput(true, new BigDecimal("10"), 180, 365));
        MaintenancePricingResponse separated = maintenanceService.evaluate(new MaintenancePricingRequest(
                "USD",
                MaintenanceBasis.LICENCE_NET,
                new BigDecimal("2500.00"),
                new BigDecimal("64"),
                new BigDecimal("80"),
                new BigDecimal("80"),
                new BigDecimal("32000.00"),
                90,
                List.of(optInReinstatement),
                92,
                365,
                new BigDecimal("1250.00"),
                provenance));

        assertThat(separated.forwardMaintenanceAmount()).isEqualByComparingTo("2016.44");
        assertThat(separated.arrearsAmount()).isEqualByComparingTo("1250.00");
        assertThat(separated.reinstatement().backMaintenanceAmount()).isEqualByComparingTo("7890.41");
        assertThat(separated.reinstatementFeeAmount()).isEqualByComparingTo("789.04");
        assertThat(separated.reinstatement().totalReinstatementAmount()).isEqualByComparingTo("8679.45");
        assertThat(separated.totalDue()).isEqualByComparingTo("11945.89");

        // 3. Reinstatement remains default OFF (Decision 6 NEEDS_OWNER): lapsedDays > 0 without opt-in fails 422
        assertThatThrownBy(() -> maintenanceService.evaluate(new MaintenancePricingRequest(
                "USD", MaintenanceBasis.LICENCE_NET, new BigDecimal("2500.00"),
                new BigDecimal("64"), null, null, null, 30, List.of(clause20Pct))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MaintenancePricingService.REINSTATEMENT_NOT_ENABLED);
                });
    }

    @Test
    @DisplayName("T21 (DRG-573 & DRG-1026): $50,000 gross / $5,000 prepaid + $3,500 trade-in -> $41,500 due & $50,000 ongoing recurring separated + explicit $3.20 reconciliation")
    void t21_conversionSettlementSeparatesOngoingRecurringFromYear1DueAndReconciles320Delta() {
        ConversionPricingService conversionService = new ConversionPricingService();

        ConversionPricingRequest req = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 12, 15),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"),
                new BigDecimal("1.6"),
                QuantityRoundingMode.HALF_UP,
                1,
                new BigDecimal("20000.00"),
                new BigDecimal("2.5"),
                null,
                null,
                List.of(
                        new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "Unused Prepaid Maintenance",
                                new BigDecimal("5000.00"), null, null, null, "CRED-PREPAID-5000"),
                        new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "Perpetual Trade-In",
                                null, new BigDecimal("10000.00"), new BigDecimal("40"), new BigDecimal("3500.00"),
                                "CRED-TRADEIN-3500")),
                true,
                new CreditTransferInput("CONTRACT-ONPREM-1", "CONTRACT-SAAS-1", LocalDate.of(2027, 6, 30)));

        ConversionPricingResponse res = conversionService.evaluate(req);
        assertThat(res.targetQuantity()).isEqualByComparingTo("160");
        assertThat(res.grossAnnualAmount()).isEqualByComparingTo("50000.00");
        assertThat(res.appliedTotalCredit()).isEqualByComparingTo("8500.00");
        assertThat(res.netConversionAmount()).isEqualByComparingTo("41500.00");
        assertThat(res.ongoingRecurringAnnualAmount()).isEqualByComparingTo("50000.00");
        assertThat(res.credits())
                .extracting(c -> c.creditRef() + ":" + c.effectiveAmount().toPlainString()
                        + ":" + c.source() + "->" + c.target() + ":rem=" + c.remainingValue().toPlainString())
                .containsExactly(
                        "CRED-PREPAID-5000:5000.00:CONTRACT-ONPREM-1->CONTRACT-SAAS-1:rem=0.00",
                        "CRED-TRADEIN-3500:3500.00:CONTRACT-ONPREM-1->CONTRACT-SAAS-1:rem=0.00");

        // T21 per-credit source/target override + partial gross cap remainingValue reconciliation
        ConversionPricingRequest partialCapReq = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 12, 15),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"),
                new BigDecimal("1.6"),
                QuantityRoundingMode.HALF_UP,
                1,
                new BigDecimal("2400.00"),
                new BigDecimal("2.5"),
                null,
                null,
                List.of(
                        new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "Unused Prepaid Maintenance",
                                new BigDecimal("5000.00"), null, null, null, "CRED-PREPAID-PART",
                                "CONTRACT-MAINT-A", "CONTRACT-SAAS-1"),
                        new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "Perpetual Trade-In",
                                null, new BigDecimal("10000.00"), new BigDecimal("40"), new BigDecimal("3500.00"),
                                "CRED-TRADEIN-PART", "CONTRACT-PERP-B", "CONTRACT-SAAS-1")),
                true,
                new CreditTransferInput("CONTRACT-ONPREM-1", "CONTRACT-SAAS-1", LocalDate.of(2027, 6, 30)));
        ConversionPricingResponse partialCap = conversionService.evaluate(partialCapReq);
        assertThat(partialCap.grossAnnualAmount()).isEqualByComparingTo("6000.00");
        assertThat(partialCap.appliedTotalCredit()).isEqualByComparingTo("6000.00");
        assertThat(partialCap.unusedCredit()).isEqualByComparingTo("2500.00");
        assertThat(partialCap.credits())
                .extracting(c -> c.source() + "->" + c.target() + ":rem=" + c.remainingValue().toPlainString())
                .containsExactly(
                        "CONTRACT-MAINT-A->CONTRACT-SAAS-1:rem=0.00",
                        "CONTRACT-PERP-B->CONTRACT-SAAS-1:rem=2500.00");

        // T22 explicit display-to-authoritative reconciliation: 160 * $26.04 * 12 = $49,996.80 vs $50,000.00 -> $3.20
        assertThat(res.effectiveAnnualUnitPrice()).isEqualByComparingTo("312.5000");
        assertThat(res.effectiveMonthlyUnitPrice()).isEqualByComparingTo("26.04");
        assertThat(res.displayedMonthlyAnnualizedTotal()).isEqualByComparingTo("49996.80");
        assertThat(res.displayToAuthoritativeReconciliationDelta()).isEqualByComparingTo("3.20");
    }

    @Test
    @DisplayName("T22 (DRG-573 & DRG-1026): Shared persistent migration_credit_consumptions ledger blocks double consumption across immediate conversion & phased hybrid migration retry")
    void t22_sharedCreditConsumptionLedgerBlocksDoubleConsumptionAcrossImmediateAndHybridRetry() {
        InMemoryMigrationCreditConsumptionLedger ledger = new InMemoryMigrationCreditConsumptionLedger();
        ConversionPricingService conversionService = new ConversionPricingService(
                new CurrencyRounding(RoundingMode.HALF_UP), ledger);
        HybridMigrationPolicy hybridPolicy = new HybridMigrationPolicy(12, ledger);

        ConversionPricingRequest conversionReq = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 12, 15),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"),
                new BigDecimal("1.6"),
                QuantityRoundingMode.HALF_UP,
                1,
                new BigDecimal("20000.00"),
                new BigDecimal("2.5"),
                null,
                null,
                List.of(
                        new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "Unused Prepaid",
                                new BigDecimal("5000.00"), null, null, null, "CRED-PREPAID-5000"),
                        new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "Perpetual Trade-In",
                                null, new BigDecimal("10000.00"), new BigDecimal("40"), new BigDecimal("3500.00"),
                                "CRED-TRADEIN-3500")),
                true,
                new CreditTransferInput("CONTRACT-ONPREM-1", "CONTRACT-SAAS-1", LocalDate.of(2027, 6, 30)));

        // 1. Immediate conversion claims both credits in shared ledger
        ConversionPricingResponse committed = conversionService.consumeCredits(TENANT_A, ACTOR, conversionReq);
        assertThat(committed.netConversionAmount()).isEqualByComparingTo("41500.00");
        assertThat(ledger.size()).isEqualTo(2);
        assertThat(ledger.isConsumed(TENANT_A, "CRED-PREPAID-5000")).isTrue();
        assertThat(ledger.isConsumed(TENANT_A, "CRED-TRADEIN-3500")).isTrue();

        // 2. Retrying immediate conversion with same creditRef fails closed 409 MIGRATION_CREDIT_ALREADY_CONSUMED
        assertThatThrownBy(() -> conversionService.consumeCredits(TENANT_A, ACTOR, conversionReq))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });

        // 3. Attempting phased hybrid migration using already-consumed CRED-TRADEIN-3500 fails closed 409 with zero period mutation!
        HybridFixture hybridRetry = buildHybridFixture("CRED-TRADEIN-3500", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1");
        HybridMigrationPolicy.Plan retryPlan = hybridPolicy.prepare(hybridRetry.context, hybridRetry.products);
        assertThatThrownBy(() -> hybridPolicy.apply(retryPlan, hybridRetry.lines,
                new CreditConsumptionContext(TENANT_A, ACTOR, "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1", true)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        // Zero mutation on declining line period
        assertThat(hybridRetry.lines.getFirst().getPricedPeriods().getFirst().getMigrationCredit()).isNull();
        assertThat(hybridRetry.lines.getFirst().getPricedPeriods().getFirst().getPeriodAmount())
                .isEqualByComparingTo("6000.00");

        // 4. Reverse direction: fresh hybrid credit consumed via PHASED_MIGRATION blocks subsequent immediate conversion!
        HybridFixture freshHybrid = buildHybridFixture("CRED-HYBRID-3000", "CONTRACT-ONPREM-2", "CONTRACT-SAAS-2");
        HybridMigrationPolicy.Plan freshPlan = hybridPolicy.prepare(freshHybrid.context, freshHybrid.products);
        hybridPolicy.apply(freshPlan, freshHybrid.lines,
                new CreditConsumptionContext(TENANT_A, ACTOR, "CONTRACT-ONPREM-2", "CONTRACT-SAAS-2", true));
        assertThat(freshHybrid.lines.getFirst().getPricedPeriods().getFirst().getMigrationCredit())
                .isEqualByComparingTo("3000.00");
        assertThat(ledger.findConsumption(TENANT_A, "CRED-HYBRID-3000"))
                .isPresent()
                .get()
                .extracting(MigrationCreditConsumptionLedger.CreditConsumptionRecord::consumptionChannel)
                .isEqualTo(MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION);

        ConversionPricingRequest reverseRetry = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 12, 15), ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"), new BigDecimal("1.6"), QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("20000.00"), new BigDecimal("2.5"), null, null,
                List.of(new CreditEntryInput(ConversionCreditType.FIXED, "Retry Hybrid Credit",
                        new BigDecimal("3000.00"), null, null, null, "CRED-HYBRID-3000")),
                true,
                new CreditTransferInput("CONTRACT-ONPREM-2", "CONTRACT-SAAS-2", LocalDate.of(2027, 6, 30)));
        assertThatThrownBy(() -> conversionService.consumeCredits(TENANT_A, ACTOR, reverseRetry))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });

        // 5. Tenant isolation: TENANT_B can consume same creditRef independently without collision
        ConversionPricingResponse tenantBOk = conversionService.consumeCredits(TENANT_B, ACTOR, reverseRetry);
        assertThat(tenantBOk.appliedTotalCredit()).isEqualByComparingTo("3000.00");

        // 6. Read-only simulate (persistConsumption=false) never writes to ledger yet blocks already-consumed credit
        HybridFixture simFresh = buildHybridFixture("CRED-SIM-ONLY", "CONTRACT-ONPREM-3", "CONTRACT-SAAS-3");
        HybridMigrationPolicy.Plan simPlan = hybridPolicy.prepare(simFresh.context, simFresh.products);
        int sizeBeforeSim = ledger.size();
        hybridPolicy.apply(simPlan, simFresh.lines,
                new CreditConsumptionContext(TENANT_A, ACTOR, "CONTRACT-ONPREM-3", "CONTRACT-SAAS-3", false));
        assertThat(ledger.size()).isEqualTo(sizeBeforeSim);
        assertThat(ledger.isConsumed(TENANT_A, "CRED-SIM-ONLY")).isFalse();
    }

    private record HybridFixture(PricingContext context, Map<String, PricingProduct> products, List<PricingLineResult> lines) {
    }

    private static HybridFixture buildHybridFixture(String creditRef, String sourceContractId, String targetContractId) {
        Map<String, Object> declMeta = new LinkedHashMap<>();
        declMeta.put("pairId", "pair-1");
        declMeta.put("role", "DECLINING");
        declMeta.put("startMonth", 1);
        declMeta.put("months", 6);
        declMeta.put("bookValue", new BigDecimal("10000"));
        declMeta.put("creditRef", creditRef);
        declMeta.put("sourceContractId", sourceContractId);
        declMeta.put("targetContractId", targetContractId);

        Map<String, Object> riseMeta = new LinkedHashMap<>();
        riseMeta.put("pairId", "pair-1");
        riseMeta.put("role", "RISING");
        riseMeta.put("startMonth", 1);
        riseMeta.put("months", 6);

        PricingLineRequest decliningReq = PricingLineRequest.builder()
                .productExternalId("PROD-ONPREM-SUP")
                .lineItemType(ProductType.ONPREM_SUPPORT.name())
                .billingFrequency("ANNUAL")
                .schedule(List.of(
                        RampStep.builder().sequence(1).startMonth(1).months(6).quantity(10).unitPrice(new BigDecimal("100")).build(),
                        RampStep.builder().sequence(2).startMonth(7).months(6).quantity(0).unitPrice(new BigDecimal("100")).build()))
                .metadata(Map.of("hybridMigration", declMeta))
                .build();
        PricingLineRequest risingReq = PricingLineRequest.builder()
                .productExternalId("PROD-SAAS-RAMP")
                .lineItemType(ProductType.HYBRID_MIGRATION_RAMP.name())
                .billingFrequency("ANNUAL")
                .schedule(List.of(
                        RampStep.builder().sequence(1).startMonth(1).months(6).quantity(10).unitPrice(new BigDecimal("150")).build(),
                        RampStep.builder().sequence(2).startMonth(7).months(6).quantity(20).unitPrice(new BigDecimal("150")).build()))
                .metadata(Map.of("hybridMigration", riseMeta))
                .build();

        PricingContext context = PricingContext.builder()
                .currency("USD")
                .durationInMonths(12)
                .lineItems(List.of(decliningReq, risingReq))
                .build();

        Map<String, PricingProduct> products = Map.of(
                "PROD-ONPREM-SUP", PricingProduct.builder().externalId("PROD-ONPREM-SUP").productType(ProductType.ONPREM_SUPPORT).currency("USD").build(),
                "PROD-SAAS-RAMP", PricingProduct.builder().externalId("PROD-SAAS-RAMP").productType(ProductType.HYBRID_MIGRATION_RAMP).currency("USD").build());

        PricedPeriod p1 = PricedPeriod.builder()
                .sequence(1).startMonth(1).months(6).quantity(10)
                .netMonthly(new BigDecimal("1000.00")).periodAmount(new BigDecimal("6000.00"))
                .explanationCodes(new ArrayList<>()).waterfall(new ArrayList<>()).build();
        PricedPeriod p2 = PricedPeriod.builder()
                .sequence(2).startMonth(7).months(6).quantity(0)
                .netMonthly(BigDecimal.ZERO).periodAmount(new BigDecimal("0.00"))
                .explanationCodes(new ArrayList<>()).waterfall(new ArrayList<>()).build();

        PricingLineResult declResult = PricingLineResult.builder()
                .productExternalId("PROD-ONPREM-SUP")
                .pricedPeriods(List.of(p1, p2))
                .metadata(new LinkedHashMap<>())
                .build();
        PricingLineResult riseResult = PricingLineResult.builder()
                .productExternalId("PROD-SAAS-RAMP")
                .pricedPeriods(List.of())
                .metadata(new LinkedHashMap<>())
                .build();

        return new HybridFixture(context, products, List.of(declResult, riseResult));
    }
}
