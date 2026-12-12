package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPriceMode;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyRequest;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyResponse;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.ChargeType;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.CreditPolicy;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.TerminationFeePolicy;
import com.opencrm.pricing.amendment.AmendmentPricePolicyService;
import com.opencrm.pricing.amendment.ApprovalRefVerifier;
import com.opencrm.pricing.amendment.ApprovalRefVerifier.ApprovalRefVerificationResult;
import com.opencrm.pricing.contracted.ContractedPrice;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.contracted.ContractedPriceRepository;
import com.opencrm.pricing.contracted.ContractedPriceService;
import com.opencrm.pricing.contracted.RecordContractedPriceRequest;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.DiscountBreakdown;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.MultiPeriodGovernanceResult;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.PeriodEvaluationInput;
import com.opencrm.pricing.procedure.LineInputs;
import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.MarginFacts.BandPosition;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureDefinition;
import com.opencrm.pricing.procedure.WaterfallExecution;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.rebate.RebateAccrual;
import com.opencrm.pricing.rebate.RebateAccrualRepository;
import com.opencrm.pricing.rebate.RebateAccruedEvent;
import com.opencrm.pricing.rebate.RebateDtos.AccrueRebateRequest;
import com.opencrm.pricing.rebate.RebateDtos.RebateAccrualDto;
import com.opencrm.pricing.rebate.RebateProgram;
import com.opencrm.pricing.rebate.RebateProgramRepository;
import com.opencrm.pricing.rebate.RebateProgramStatus;
import com.opencrm.pricing.rebate.RebateService;
import com.opencrm.pricing.rebate.RebateType;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.opencrm.pricing.procedure.ProcedureStageType.ADJUSTMENTS;
import static com.opencrm.pricing.procedure.ProcedureStageType.CONTRACTED_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.LIST_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.MARGIN_GUIDANCE;
import static com.opencrm.pricing.procedure.ProcedureStageType.TIER_VOLUME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wave 51 (W51.1) end-to-end acceptance regression suite covering the Dec 11
 * Approved Pricing Amendment numeric scenarios across {@link PricingExecutionService},
 * {@link ContractedPriceService}, {@link AmendmentPricePolicyService}, {@link WaterfallExecutor},
 * {@link CommercialDiscountAndFloorEvaluator}, and {@link RebateService}:
 *
 * <ul>
 *   <li>T01..T03 (DRG-1027 A1): FINAL ($9,600.00) vs explicit BASE ($8,832.00) identically across
 *       execute/simulate/simulateBulk, zero audit writes on simulation, and FINAL reset-to-list refusal.</li>
 *   <li>T13..T14 (DRG-1031 A5 + AC-AM-5): Feb 20-29, 2028 opening stub + March = $39,000.00;
 *       boundary start = 0 stub; 100->80 @ $10 = $800.00 recurring run rate; $120 * -4 * 92/365 ->
 *       $120.99 credit + $50.00 fee = -$70.99 ($50.00 with NO_CREDIT); digest-bound override verification.</li>
 *   <li>T18..T19 (DRG-1030 A8): exclusivity groups, $100 -> $80 -> $72 (28% total erosion, 10% discretionary),
 *       exact $55 / 25% floor ($73.34 passes, $73.33 fails), and independent per-period breach isolation.</li>
 * </ul>
 */
@Tag("unit")
@DisplayName("Wave 51 Loop 2 Acceptance Suite: T01..T03 (A1), T13..T14 (A5 + AC-AM-5), T18..T19 (A8), and Rebate Accrual")
class PricingAmendmentsLoop2AcceptanceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final LocalDate PRICING_DATE = LocalDate.of(2026, 12, 12);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    private static final String TIER_8_PCT_DRL = """
            package tier;
            import com.opencrm.pricing.waterfall.PricingLineResult;
            import java.math.BigDecimal;
            import java.math.RoundingMode;
            rule "Tier 8 percent for qty >= 100"
            no-loop true
            when
                $line : PricingLineResult(quantity >= 100)
            then
                BigDecimal discounted = $line.getUnitPrice().multiply(new BigDecimal("0.92")).setScale(6, RoundingMode.HALF_UP);
                $line.setUnitPrice(discounted);
                $line.setFinalPrice(discounted.multiply(BigDecimal.valueOf($line.getQuantity())));
            end
            """;

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    @DisplayName("T01..T03 (DRG-1027 A1 + DRG-1030): 120 units, $100 list, $80 contracted, 8% tier -> FINAL=$9,600.00 & BASE=$8,832.00 identically across execute/simulate/simulateBulk, 0 simulation audit rows, FINAL reset-to-list rejected")
    void t01ThroughT03ContractedFinalVsBaseUnifiedExecutionAndRebateAccrual() {
        ContractedPriceRepository cpRepo = mock(ContractedPriceRepository.class);
        CustomerRepository customers = mock(CustomerRepository.class);
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        when(customers.findByExternalIdAndDeletedFalse("CUST-1"))
                .thenReturn(Optional.of(Customer.builder().externalId("CUST-1").name("Acme").build()));
        when(cpRepo.saveAndFlush(any(ContractedPrice.class))).thenAnswer(inv -> {
            ContractedPrice entity = inv.getArgument(0);
            if (entity.getUuid() == null) {
                entity.setUuid(UUID.randomUUID().toString());
            }
            return entity;
        });

        ContractedPriceService cpService = new ContractedPriceService(cpRepo, customers, outbox, CLOCK);
        ContractedPriceDto recordedFinal = cpService.record(new RecordContractedPriceRequest(
                "CUST-1", "SKU-1", "USD", d("80.00"),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "MSA-FINAL"));
        assertThat(recordedFinal.applicationMode()).isEqualTo(ContractedPriceApplicationMode.FINAL);

        ContractedPriceDto recordedBase = cpService.record(new RecordContractedPriceRequest(
                "CUST-1", "SKU-1", "USD", d("80.00"),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "MSA-BASE",
                ContractedPriceApplicationMode.BASE,
                List.of("TIER_VOLUME", "Tier 8 percent for qty >= 100")));
        assertThat(recordedBase.applicationMode()).isEqualTo(ContractedPriceApplicationMode.BASE);

        ContractedPriceLookup lookup = mock(ContractedPriceLookup.class);
        PricingAuditLogRepository auditRepo = mock(PricingAuditLogRepository.class);
        PricingExecutionService executionService = buildExecutionService(auditRepo, lookup);

        // T01: FINAL -> $9,600.00 across execute, simulate, simulateBulk (0 audit writes in simulation)
        when(lookup.find("CUST-1", "SKU-1", "USD", PRICING_DATE)).thenReturn(Optional.of(recordedFinal));
        PricingResult simFinal = executionService.simulate(pricingContext());
        BulkPricingSimulationResponse bulkFinal = executionService.simulateBulk(List.of(pricingContext()));
        verify(auditRepo, never()).save(any());
        PricingResult execFinal = executionService.execute(pricingContext());
        verify(auditRepo, times(1)).save(any());

        assertThat(execFinal.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("9600.00");
        assertThat(simFinal.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("9600.00");
        assertThat(bulkFinal.getResults().getFirst().getLineResults().getFirst().getFinalPrice())
                .isEqualByComparingTo("9600.00");

        // T02: BASE permitting 8% tier -> $8,832.00 across execute, simulate, simulateBulk
        when(lookup.find("CUST-1", "SKU-1", "USD", PRICING_DATE)).thenReturn(Optional.of(recordedBase));
        PricingResult simBase = executionService.simulate(pricingContext());
        BulkPricingSimulationResponse bulkBase = executionService.simulateBulk(List.of(pricingContext()));
        PricingResult execBase = executionService.execute(pricingContext());
        verify(auditRepo, times(2)).save(any());

        assertThat(execBase.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("8832.00");
        assertThat(simBase.getLineResults().getFirst().getFinalPrice()).isEqualByComparingTo("8832.00");
        assertThat(bulkBase.getResults().getFirst().getLineResults().getFirst().getFinalPrice())
                .isEqualByComparingTo("8832.00");

        // T03: Rule attempting RESET_TO_LIST on FINAL contracted price fails closed
        WaterfallExecutor waterfall = new WaterfallExecutor();
        LineInputs resetAttempt = new LineInputs(
                "SKU-1", 120, d("100.00"), d("80.00"),
                List.of(),
                List.of(new Adjustment("reset-rule", "Reset to List", Adjustment.Kind.RESET_TO_LIST, BigDecimal.ZERO, 100)),
                d("55.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"),
                ContractedPriceApplicationMode.FINAL,
                List.of());
        assertThatThrownBy(() -> waterfall.execute(
                new ProcedureDefinition("std", 1, List.of(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE)),
                resetAttempt))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("CONTRACTED_PRICE_FINAL_RESET_FORBIDDEN");
                });

        // Rebate accrual on the $8,832.00 BASE net amount at 5% -> $441.60 USD
        RebateProgramRepository rebateProgRepo = mock(RebateProgramRepository.class);
        RebateAccrualRepository rebateAccrualRepo = mock(RebateAccrualRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        UUID progId = UUID.randomUUID();
        when(rebateProgRepo.findByIdAndTenantId(progId, TENANT_A)).thenReturn(Optional.of(RebateProgram.builder()
                .id(progId).tenantId(TENANT_A).partnerId("partner-1").programCode("P5").name("5% Net")
                .currency("USD").rebateType(RebateType.PERCENT_OF_NET).ratePct(d("5.0000"))
                .effectiveFrom(LocalDate.of(2026, 1, 1)).effectiveTo(LocalDate.of(2026, 12, 31))
                .status(RebateProgramStatus.ACTIVE).createdBy("oid-admin")
                .createdAt(CLOCK.instant()).updatedAt(CLOCK.instant()).build()));
        when(rebateAccrualRepo.findByTenantIdAndProgramIdAndIdempotencyKey(TENANT_A, progId, "q-base-1"))
                .thenReturn(Optional.empty());
        when(rebateAccrualRepo.saveAndFlush(any(RebateAccrual.class))).thenAnswer(inv -> inv.getArgument(0));

        RebateService rebateService = new RebateService(
                rebateProgRepo, rebateAccrualRepo, new CurrencyRounding(RoundingMode.HALF_UP), publisher, CLOCK);
        RebateAccrualDto accrued = rebateService.accrueRebate(TENANT_A, "oid-deal-desk", new AccrueRebateRequest(
                progId, "partner-1", "C-BASE-1", "q-base-1",
                execBase.getLineResults().getFirst().getFinalPrice(), "USD", PRICING_DATE));
        assertThat(accrued.accruedAmount()).isEqualByComparingTo("441.60");
        verify(publisher, times(1)).publishEvent(any(RebateAccruedEvent.class));
    }

    @Test
    @DisplayName("T13..T14 (DRG-1031 A5 + AC-AM-5): Feb 20-29, 2028 opening stub + March = $39,000.00; boundary start = 0 stub; 100->80 @ $10 = $800.00 run rate; -$70.99 / $50.00 settlement; digest-bound override check")
    void t13AndT14OpeningStubSeparatedSettlementAndDigestBoundOverride() {
        ApprovalRefVerifier digestVerifier = new ApprovalRefVerifier() {
            @Override
            public ApprovalRefVerificationResult verify(String ref, String tenantId) {
                return ApprovalRefVerificationResult.validApproved(42L, tenantId);
            }

            @Override
            public ApprovalRefVerificationResult verify(String ref, String tenantId,
                                                        String quoteId, Integer revision, String pricingDigest) {
                if ("sha256:approved-95".equals(pricingDigest) && "Q-AM-1".equals(quoteId) && Integer.valueOf(3).equals(revision)) {
                    return ApprovalRefVerificationResult.validApproved(42L, tenantId);
                }
                return ApprovalRefVerificationResult.bindingMismatch(42L, tenantId);
            }
        };
        AmendmentPricePolicyService service = new AmendmentPricePolicyService(
                null, singleProvider(digestVerifier), new CurrencyRounding(RoundingMode.HALF_UP));

        // T13a: Leap-year Feb 20-29, 2028 (10 inclusive days / 29) @ $29,000/month + March = $39,000.00
        AmendmentPricePolicyResponse stubPlusMarch = service.evaluate(new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING,
                BigDecimal.ONE, d("29000.00"),
                LocalDate.of(2028, 2, 20), null, null, null, null,
                null, null, null, null, null,
                null, null, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null,
                null, LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29), 1,
                null, null, null));
        assertThat(stubPlusMarch.openingStubDays()).isEqualTo(10);
        assertThat(stubPlusMarch.openingStubAmount()).isEqualByComparingTo("10000.00");
        assertThat(stubPlusMarch.followingPeriodsAmount()).isEqualByComparingTo("29000.00");
        assertThat(stubPlusMarch.grossAmount()).isEqualByComparingTo("39000.00");
        assertThat(stubPlusMarch.netAmount()).isEqualByComparingTo("39000.00");

        // T13b: Boundary start (Feb 1, 2028) has ZERO opening stub
        AmendmentPricePolicyResponse boundaryStart = service.evaluate(new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING,
                BigDecimal.ONE, d("29000.00"),
                LocalDate.of(2028, 2, 1), null, null, null, null,
                null, null, null, null, null,
                null, null, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null,
                null, LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29), 1,
                null, null, null));
        assertThat(boundaryStart.openingStubDays()).isZero();
        assertThat(boundaryStart.openingStubAmount()).isEqualByComparingTo("0.00");
        assertThat(boundaryStart.grossAmount()).isEqualByComparingTo("58000.00");

        // T14a: 100 -> 80 seats at $10 = $800.00 recurring run rate cleanly separated from settlement
        AmendmentPricePolicyResponse seatReduction = service.evaluate(new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING,
                new BigDecimal("-20"), d("10.00"),
                null, null, null, null, null,
                null, null, null, null, null,
                92, 365, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null,
                new BigDecimal("80"), null, null, null,
                null, null, null));
        assertThat(seatReduction.recurringRunRate()).isEqualByComparingTo("800.00");
        assertThat(seatReduction.amountDueNow()).isEqualByComparingTo("0.00");

        // T14b: $120 rate, -4 units, 92/365 -> $120.99 credit + $50.00 fee = -$70.99 (and $50.00 with NO_CREDIT)
        AmendmentPricePolicyResponse creditWithFee = service.evaluate(new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING,
                new BigDecimal("-4"), d("120.00"),
                null, null, null, null, null,
                null, null, null, null, null,
                92, 365, CreditPolicy.PRORATED_CREDIT, TerminationFeePolicy.EXPLICIT_FEE, d("50.00")));
        assertThat(creditWithFee.unusedServiceCredit()).isEqualByComparingTo("120.99");
        assertThat(creditWithFee.terminationFeeAmount()).isEqualByComparingTo("50.00");
        assertThat(creditWithFee.amountDueNow()).isEqualByComparingTo("-70.99");
        assertThat(creditWithFee.netAmount()).isEqualByComparingTo("-70.99");

        AmendmentPricePolicyResponse noCreditWithFee = service.evaluate(new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING,
                new BigDecimal("-4"), d("120.00"),
                null, null, null, null, null,
                null, null, null, null, null,
                92, 365, CreditPolicy.NO_CREDIT, TerminationFeePolicy.EXPLICIT_FEE, d("50.00")));
        assertThat(noCreditWithFee.unusedServiceCredit()).isEqualByComparingTo("0.00");
        assertThat(noCreditWithFee.amountDueNow()).isEqualByComparingTo("50.00");

        // AC-AM-5: digest-bound OVERRIDE succeeds on matching digest and fails closed on drifted digest
        AmendmentPricePolicyResponse approvedOverride = service.evaluate(new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING,
                new BigDecimal("5"), d("120.00"),
                null, null, null, null, null,
                true, "user:vp-1", "STRATEGIC", d("95.00"), "APR-42",
                92, 365, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null,
                null, null, null, null,
                "Q-AM-1", 3, "sha256:approved-95"), TENANT_A);
        assertThat(approvedOverride.effectiveUnitPrice()).isEqualByComparingTo("95.0000");
        assertThat(approvedOverride.overrideEvidence().approvalRef()).isEqualTo("APR-42");

        AmendmentPricePolicyRequest driftedDigest = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING,
                new BigDecimal("5"), d("120.00"),
                null, null, null, null, null,
                true, "user:vp-1", "STRATEGIC", d("94.00"), "APR-42",
                92, 365, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null,
                null, null, null, null,
                "Q-AM-1", 3, "sha256:drifted-94");
        assertThatThrownBy(() -> service.evaluate(driftedDigest, TENANT_A))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(AmendmentPricePolicyService.APPROVAL_REF_BINDING_MISMATCH);
                });
    }

    @Test
    @DisplayName("T18..T19 (DRG-1030 A8): exclusivity winner selection, $100->$80->$72 (28% total erosion & 10% discretionary), exact $55/25% floor ($73.34 pass, $73.33 fail), and per-period breach isolation")
    void t18AndT19StackingExclusivityErosionExactFloorAndPerPeriodIsolation() {
        WaterfallExecutor waterfall = new WaterfallExecutor();
        ProcedureDefinition proc = new ProcedureDefinition("std", 1, List.of(LIST_PRICE, ADJUSTMENTS, MARGIN_GUIDANCE));
        Guidance band = new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2");

        // Exclusivity group picks single best price (promo-b 15% beats promo-a 10%) while non-exclusive compounds
        WaterfallExecution stacked = waterfall.execute(proc, new LineInputs(
                "SKU-1", 10, d("100.00"), null, List.of(),
                List.of(
                        new Adjustment("promo-a", "Promo 10%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.10"), 20, "promo"),
                        new Adjustment("promo-b", "Promo 15%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.15"), 10, "promo"),
                        new Adjustment("loyalty", "Loyalty 10%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.10"), 5, null)),
                d("55.00"), band));
        assertThat(stacked.netUnitPrice()).isEqualTo(d("76.500000"));
        assertThat(stacked.elements()).extracting(PriceElement::ruleId).containsExactly(null, "promo-b", "loyalty");

        // $100 list -> $80 agreement -> $72 net = 28% total erosion & 10% discretionary discount
        CommercialDiscountAndFloorEvaluator evaluator = new CommercialDiscountAndFloorEvaluator();
        DiscountBreakdown breakdown = evaluator.computeDiscountBreakdown(d("100.00"), d("80.00"), d("72.00"));
        assertThat(breakdown.totalReductionFromListPct()).isEqualTo(d("0.2800"));
        assertThat(breakdown.discretionaryDiscountPct()).isEqualTo(d("0.1000"));

        // Exact algebraic floor: $55 cost at 25% minimum requires >= $73.34 ($73.33 fails)
        WaterfallExecution failsAt7333 = waterfall.execute(proc,
                new LineInputs("SKU-1", 1, d("73.33"), null, List.of(), List.of(), d("55.00"), band));
        WaterfallExecution passesAt7334 = waterfall.execute(proc,
                new LineInputs("SKU-1", 1, d("73.34"), null, List.of(), List.of(), d("55.00"), band));
        assertThat(failsAt7333.margin().position()).isEqualTo(BandPosition.BELOW_FLOOR);
        assertThat(passesAt7334.margin().position()).isEqualTo(BandPosition.BELOW_TARGET);

        // High-margin Period 2 ($120) never masks failing Period 1 ($73.33)
        MultiPeriodGovernanceResult multi = evaluator.evaluatePeriods(List.of(
                new PeriodEvaluationInput("P1", d("100.00"), d("80.00"), d("73.33"), d("55.00"), band, d("70.00"), d("150.00"), 10),
                new PeriodEvaluationInput("P2", d("100.00"), d("100.00"), d("100.00"), d("55.00"), band, d("70.00"), d("150.00"), 10)));
        assertThat(multi.anyBreach()).isTrue();
        assertThat(multi.breachedPeriodIds()).containsExactly("P1");
        assertThat(multi.periodOutcomes().get(0).guidanceFloorBreached()).isTrue();
        assertThat(multi.periodOutcomes().get(1).anyBreach()).isFalse();
    }

    private PricingExecutionService buildExecutionService(
            PricingAuditLogRepository auditRepo, ContractedPriceLookup lookup) {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("CUST-1"))
                .thenReturn(Optional.of(Customer.builder().externalId("CUST-1").name("Acme").build()));
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        RuleRepository rules = mock(RuleRepository.class);
        when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("tier-rules").build()));
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(Rule.builder().id(1L).name("Tier 8 percent for qty >= 100")
                        .priority(10).content(TIER_8_PCT_DRL).build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency("USD")
                .entries(Map.of("SKU-1", ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(d("100.00")).currency("USD").build()))
                .build());
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("SKU-1").currency("USD").productType(ProductType.SAAS_SEAT_NAMED).build()));

        PricingExecutionService service = new PricingExecutionService(
                customers, products, ruleSets, rules, books, auditRepo,
                new PricingContextValidator(), new MetricsCalculator(),
                new ObjectMapper().findAndRegisterModules(),
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        service.setClock(CLOCK);
        service.setContractedPriceLookup(lookup);
        return service;
    }

    private static PricingContext pricingContext() {
        return PricingContext.builder()
                .customerExternalId("CUST-1")
                .quoteExternalId("Q-W51-1")
                .region("NA")
                .currency("USD")
                .durationInMonths(12)
                .pricingDate(PRICING_DATE)
                .lineItems(List.of(PricingLineRequest.builder().productExternalId("SKU-1").quantity(120).build()))
                .build();
    }

    private static <T> ObjectProvider<T> singleProvider(T instance) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) throws BeansException {
                return instance;
            }

            @Override
            public T getIfAvailable() throws BeansException {
                return instance;
            }

            @Override
            public T getIfUnique() throws BeansException {
                return instance;
            }

            @Override
            public T getObject() throws BeansException {
                return instance;
            }
        };
    }
}
