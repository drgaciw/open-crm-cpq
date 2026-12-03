package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.customer.CustomerSegment;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingContextValidator;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.margin.CostBasisMarginEvaluator;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.guidance.GuidanceBandDto;
import com.opencrm.pricing.guidance.GuidanceBandResolution;
import com.opencrm.pricing.guidance.GuidanceBandScope;
import com.opencrm.pricing.guidance.GuidanceBandService;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductType;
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
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.CannotAcquireLockException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The advice sits beside the deterministic price from the real execution service and Drools engine. */
@Tag("unit")
@DisplayName("DRG-440 PriceOptimizationService")
class PriceOptimizationServiceTest {

    private static final LocalDate PRICING_DATE = LocalDate.of(2026, 12, 1);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T10:15:30Z"), ZoneOffset.UTC);

    /** Discounts P1 by 10 a unit and sends the pricing to approval. */
    private static final String DRL = """
            package optimize;
            import com.opencrm.pricing.waterfall.PricingLineResult;
            import java.math.BigDecimal;
            rule "Discount and route"
            no-loop true
            when
                $line : PricingLineResult(productExternalId == "P1")
            then
                $line.setFinalPrice($line.getFinalPrice().subtract(new BigDecimal(10 * $line.getQuantity())));
                $line.getExplanationCodes().add("ROUTED");
            end
            """;

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final GuidanceBandService bands = mock(GuidanceBandService.class);
    private final CostBasisLookup costs = mock(CostBasisLookup.class);
    private final ContractedPriceLookup contracted = mock(ContractedPriceLookup.class);
    private final AuditTrailService auditTrail = mock(AuditTrailService.class);
    private final PricingAuditLogRepository pricingAudit = mock(PricingAuditLogRepository.class);

    @Test
    void advisesBesideTheCurrentPriceAndLeavesPricingAndApprovalAsSimulateHasThem() {
        PricingExecutionService execution = execution(CustomerSegment.ENTERPRISE);
        bandAndCost();
        PricingResult before = execution.simulate(context());

        PriceOptimizationResponse response = service(execution).optimize(request("USD", 5));

        PriceOptimizationResponse.Line line = response.lines().get(0);
        assertThat(response.advisory()).isTrue();
        assertThat(response.modelVersion()).isEqualTo("target-margin-v1");
        assertThat(line.listUnitPrice()).isEqualByComparingTo("100");
        assertThat(line.currentUnitPrice()).isEqualByComparingTo("90");
        assertThat(line.recommendation().element().advisory()).isTrue();
        assertThat(line.recommendation().element().runningUnitPrice()).isEqualByComparingTo("80");
        assertThat(response.currentPricing().approvalState()).isEqualTo(before.getApprovalState());
        assertThat(response.currentPricing().approvalTier()).isEqualTo(before.getApprovalTier());
        assertThat(response.currentPricing().explanationCodes()).isEqualTo(before.getExplanationCodes());
        PricingResult after = execution.simulate(context());
        assertThat(after.getLineResults().get(0).getFinalPrice())
                .isEqualByComparingTo(before.getLineResults().get(0).getFinalPrice());
        verifyNoInteractions(pricingAudit);
        // volume is the line quantity, the segment is the stored customer's, the cost is today's
        verify(bands).getGuidanceBand(CustomerSegment.ENTERPRISE, "P1", BigDecimal.valueOf(5), PRICING_DATE);
        verify(costs).find("P1", LocalDate.of(2026, 12, 2));
    }

    @Test
    void adviceInsideTheBandCannotClearTheMarginPolicyOnTheCurrentPrice() {
        PricingExecutionService execution = execution(CustomerSegment.ENTERPRISE);
        execution.setMarginConfiguration(MarginSource.COST_BASIS, new CostBasisMarginEvaluator(costs, CLOCK));
        bandAndCost();
        // a current unit price of 90 on a cost of 70 is a 22% margin, under the 35% floor
        UnitCost dear = new UnitCost("P1", "SEAT", new BigDecimal("70"), "USD", LocalDate.of(2026, 10, 1), 1,
                Map.of());
        when(costs.find("P1", LocalDate.of(2026, 12, 2))).thenReturn(Optional.of(dear));
        when(costs.find(eq("P1"), any(), any())).thenReturn(Optional.of(dear));
        PricingResult simulated = execution.simulate(context());
        assertThat(simulated.getApprovalState()).isEqualTo("PENDING");
        assertThat(simulated.getApprovalTier()).isEqualTo("DEAL_DESK");

        PriceOptimizationResponse response = service(execution).optimize(request("USD", 5));

        PriceRecommendation advice = response.lines().get(0).recommendation();
        assertThat(advice.element().runningUnitPrice())
                .isGreaterThan(response.lines().get(0).currentUnitPrice())
                .isBetween(advice.range().floorPrice(), advice.range().ceilingPrice());
        assertThat(response.currentPricing().approvalState()).isEqualTo("PENDING");
        assertThat(response.currentPricing().approvalTier()).isEqualTo("DEAL_DESK");
        assertThat(response.currentPricing().explanationCodes()).contains("MARGIN_BELOW_FLOOR");
    }

    @Test
    void theModelVersionIsRecordedInTheAuditTraceWithoutTheUnitCost() throws Exception {
        bandAndCost();

        PriceOptimizationResponse response = service(execution(CustomerSegment.ENTERPRISE))
                .optimize(request("USD", 5));

        ArgumentCaptor<AppendAuditEntryCommand> entry = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrail).append(entry.capture());
        assertThat(entry.getValue().aggregateType()).isEqualTo("PriceRecommendation");
        assertThat(entry.getValue().aggregateId()).isEqualTo(response.recommendationId());
        assertThat(entry.getValue().action()).isEqualTo("PriceRecommended");
        JsonNode details = mapper.readTree(entry.getValue().details());
        assertThat(details.get("modelVersion").asText()).isEqualTo("target-margin-v1");
        JsonNode recommendation = details.get("lines").get(0).get("recommendation");
        assertThat(recommendation.get("trace").get("modelVersion").asText()).isEqualTo("target-margin-v1");
        assertThat(recommendation.get("element").get("advisory").asBoolean()).isTrue();
        assertThat(entry.getValue().details()).doesNotContain("\"unitCost\"");
    }

    @Test
    void aContractedPriceMeansNoAdvice() {
        bandAndCost();
        when(contracted.find("C", "P1", "USD", PRICING_DATE)).thenReturn(Optional.of(new ContractedPriceDto("cp",
                "C", "P1", "USD", new BigDecimal("80"), PRICING_DATE, null, null, Instant.EPOCH)));

        PriceOptimizationResponse.Line line = service(execution(CustomerSegment.ENTERPRISE))
                .optimize(request("USD", 5)).lines().get(0);

        assertThat(line.recommendation()).isNull();
        assertThat(line.noRecommendationReason()).isEqualTo("CONTRACTED_PRICE_GOVERNS");
        verifyNoInteractions(bands, costs);
    }

    @Test
    void aCustomerWithoutASegmentGetsNoAdvice() {
        PriceOptimizationResponse.Line line = service(execution(null)).optimize(request("USD", 5)).lines().get(0);

        assertThat(line.noRecommendationReason()).isEqualTo("CUSTOMER_SEGMENT_MISSING");
        verifyNoInteractions(bands, costs);
    }

    @Test
    void aListPriceInAnotherCurrencyIsRejectedAndNothingIsRecorded() {
        assertThatThrownBy(() -> service(execution(CustomerSegment.ENTERPRISE)).optimize(request("EUR", 5)))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo("PRICE_OPTIMIZATION_CURRENCY_MISMATCH"));
        verifyNoInteractions(auditTrail);
    }

    @Test
    void adviceThatCannotBeRecordedIsNotReturned() {
        bandAndCost();
        when(auditTrail.append(any())).thenThrow(new CannotAcquireLockException("serialization"));

        assertThatThrownBy(() -> service(execution(CustomerSegment.ENTERPRISE)).optimize(request("USD", 5)))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo("PRICE_OPTIMIZATION_CONFLICT"));
        verify(auditTrail, times(3)).append(any());
    }

    private void bandAndCost() {
        when(bands.getGuidanceBand(any(), any(), any(), any())).thenReturn(GuidanceBandResolution.found(
                GuidanceBandDto.builder().id(7L).bandSetVersion("2026-H2").floorPct(new BigDecimal("0.20"))
                        .targetPct(new BigDecimal("0.50")).ceilingPct(new BigDecimal("0.70")).build(),
                GuidanceBandScope.PRODUCT));
        when(costs.find("P1", LocalDate.of(2026, 12, 2))).thenReturn(Optional.of(new UnitCost("P1", "SEAT",
                new BigDecimal("40"), "USD", LocalDate.of(2026, 10, 1), 1, Map.of())));
    }

    private PriceOptimizationService service(PricingExecutionService execution) {
        return new PriceOptimizationService(execution, customers, bands, costs, contracted, auditTrail,
                new CurrentActor("service:pricing-service", true), mapper, CLOCK);
    }

    private PricingExecutionService execution(CustomerSegment segment) {
        when(customers.findByExternalIdAndDeletedFalse("C"))
                .thenReturn(Optional.of(Customer.builder().externalId("C").name("C").segment(segment).build()));
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        RuleRepository rules = mock(RuleRepository.class);
        when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("rules").build()));
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(Rule.builder().id(1L).name("line rules").priority(1).content(DRL).build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency("USD")
                .entries(Map.of("P1", ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(new BigDecimal("100")).currency("USD").build()))
                .build());
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("P1").currency("USD").productType(ProductType.SAAS_SEAT_NAMED).build()));
        PricingExecutionService execution = new PricingExecutionService(customers, products, ruleSets, rules, books,
                pricingAudit, new PricingContextValidator(), new MetricsCalculator(), mapper,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        execution.setClock(CLOCK);
        return execution;
    }

    private static PriceOptimizationRequest request(String currency, int quantity) {
        return new PriceOptimizationRequest("C", currency, 12, PRICING_DATE, "Q", "NA", null,
                List.of(new PriceOptimizationRequest.Line("P1", quantity, null, null)));
    }

    private static PricingContext context() {
        return PricingContext.builder().customerExternalId("C").quoteExternalId("Q").region("NA").currency("USD")
                .durationInMonths(12).pricingDate(PRICING_DATE)
                .lineItems(List.of(PricingLineRequest.builder().productExternalId("P1").quantity(5).build()))
                .build();
    }
}
