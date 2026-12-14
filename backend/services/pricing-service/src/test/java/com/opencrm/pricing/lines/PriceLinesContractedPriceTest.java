package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.pricing.RampPriceBasis;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingContextValidator;
import com.opencrm.pricing.execution.PricingExecutionService;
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
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import com.opencrm.security.CurrentActor;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** PriceLines applies the account's contracted price to flat lines, before the rules run. */
@Tag("unit")
@DisplayName("DRG-436 PriceLines with contracted prices")
class PriceLinesContractedPriceTest {

    private static final LocalDate PRICING_DATE = LocalDate.of(2026, 12, 1);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T10:15:30Z"), ZoneOffset.UTC);

    /** Subtracts from whatever the final price already is, so the result shows what the rule started from. */
    private static final String SUBTRACTING_DRL = """
            package contracted;
            import com.opencrm.pricing.waterfall.PricingLineResult;
            import java.math.BigDecimal;
            rule "Subtract from current price"
            no-loop true
            when
                $line : PricingLineResult(productExternalId == "P1")
            then
                $line.setFinalPrice($line.getFinalPrice().subtract(new BigDecimal("500")));
            end
            """;

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final ContractedPriceLookup lookup = mock(ContractedPriceLookup.class);

    @Test
    void theContractedPriceReplacesListAndAppearsAsItsOwnStep() {
        contractedPriceFor("P1", "80");

        PriceLinesResponse response = transaction(execution(null)).price(request(flat("P1", 50)));

        PriceLinesResponse.Line line = response.lines().get(0);
        assertThat(line.steps()).extracting(pricingWaterfallStep -> pricingWaterfallStep.getDescription(), step -> plain(step.getAmount()))
                .containsExactly(step("List price x quantity", "5000"),
                        step("Contracted price", "-1000"),
                        step("Net price", "4000"));
        PricingWaterfallStep contracted = line.steps().get(1);
        assertThat(contracted.getStepType()).isEqualTo(WaterfallStepType.BASE_PRICE);
        assertThat(contracted.getRuleId()).isEqualTo("cp-P1");
        assertThat(contracted.getRunningTotal()).isEqualByComparingTo("4000");
        assertThat(line.finalPrice().amount()).isEqualByComparingTo("4000");
        assertThat(response.total().amount()).isEqualByComparingTo("4000");
        assertThat(sumOfNonNetSteps(line)).isEqualByComparingTo(line.finalPrice().amount());
    }

    @Test
    void aRuleStacksOnTopOfTheContractedPrice() {
        contractedPriceFor("P1", "80");

        PriceLinesResponse response = transaction(execution(SUBTRACTING_DRL)).price(request(flat("P1", 50)));

        PriceLinesResponse.Line line = response.lines().get(0);
        assertThat(line.steps()).extracting(pricingWaterfallStep -> pricingWaterfallStep.getDescription(), step -> plain(step.getAmount()))
                .containsExactly(step("List price x quantity", "5000"),
                        step("Contracted price", "-1000"),
                        step("Rule adjustment", "-500"),
                        step("Net price", "3500"));
        assertThat(response.total().amount()).isEqualByComparingTo("3500");
        assertThat(sumOfNonNetSteps(line)).isEqualByComparingTo(line.finalPrice().amount());
    }

    @Test
    void withoutAContractedPriceTheLineIsPricedAtList() {
        when(lookup.find(any(), any(), any(), any())).thenReturn(Optional.empty());

        PriceLinesResponse response = transaction(execution(null)).price(request(flat("P1", 50)));

        PriceLinesResponse.Line line = response.lines().get(0);
        assertThat(line.steps()).extracting(pricingWaterfallStep -> pricingWaterfallStep.getDescription(), step -> plain(step.getAmount()))
                .containsExactly(step("List price x quantity", "5000"),
                        step("Net price", "5000"));
        assertThat(line.steps()).extracting(pricingWaterfallStep -> pricingWaterfallStep.getStepType())
                .doesNotContain(WaterfallStepType.BASE_PRICE);
        assertThat(response.total().amount()).isEqualByComparingTo("5000");
        // The request's pricing date, which is a day behind the clock.
        verify(lookup).find("C", "P1", "USD", PRICING_DATE);
        verifyNoMoreInteractions(lookup);
    }

    @Test
    void executeCalledDirectlyPricesAtList() {
        contractedPriceFor("P1", "80");
        PricingContext context = PricingContext.builder()
                .customerExternalId("C")
                .quoteExternalId("Q")
                .region("NA")
                .currency("USD")
                .durationInMonths(12)
                .pricingDate(PRICING_DATE)
                .lineItems(List.of(PricingLineRequest.builder().productExternalId("P1").quantity(50).build()))
                .build();

        PricingResult result = execution(null).execute(context);

        PricingLineResult line = result.getLineResults().get(0);
        assertThat(line.getListPrice()).isEqualByComparingTo("100");
        assertThat(line.getUnitPrice()).isEqualByComparingTo("100");
        assertThat(line.getFinalPrice()).isEqualByComparingTo("5000");
        assertThat(line.getContractedPrice()).isNull();
        verifyNoInteractions(lookup);
    }

    @Test
    void aRampLineNeverLooksUpAContractedPrice() {
        contractedPriceFor("P1", "80");
        PricingExecutionService execution = execution(null);
        execution.setRampEnabled(true);
        List<RampStep> year = List.of(RampStep.builder().sequence(1).startMonth(1).months(12).quantity(1)
                .priceBasis(RampPriceBasis.DISCOUNT_FRACTION).discountFraction(BigDecimal.ZERO).build());

        PriceLinesResponse response = transaction(execution).price(request(
                new PriceLinesRequest.Line("P1", 1, "SAAS_SEAT_NAMED", "MONTHLY", year)));

        PriceLinesResponse.Line line = response.lines().get(0);
        assertThat(line.steps()).extracting(step -> step.getDescription())
                .doesNotContain("Contracted price");
        assertThat(line.finalPrice().amount()).isEqualByComparingTo("100");
        assertThat(line.steps().getLast().getRunningTotal()).isEqualByComparingTo("1200");
        verifyNoInteractions(lookup);
    }

    private void contractedPriceFor(String product, String unitPrice) {
        when(lookup.find("C", product, "USD", PRICING_DATE)).thenReturn(Optional.of(new ContractedPriceDto(
                "cp-" + product, "C", product, "USD", new BigDecimal(unitPrice),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "MSA-1", Instant.EPOCH)));
    }

    /** Real execution and Drools engine; P1 lists at USD 100. A null {@code drl} means no active rule set. */
    private PricingExecutionService execution(String drl) {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("C"))
                .thenReturn(Optional.of(Customer.builder().externalId("C").name("C").build()));
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        RuleRepository rules = mock(RuleRepository.class);
        if (drl != null) {
            when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                    .thenReturn(List.of(RuleSet.builder().id(1L).name("rules").build()));
            when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                    .thenReturn(List.of(Rule.builder().id(1L).name("line rules").priority(1).content(drl).build()));
        }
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
                mock(PricingAuditLogRepository.class), new PricingContextValidator(), new MetricsCalculator(), mapper,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        execution.setClock(CLOCK);
        return execution;
    }

    private PriceLinesTransaction transaction(PricingExecutionService execution) {
        return new PriceLinesTransaction(execution, new CurrencyRounding(RoundingMode.HALF_UP),
                mock(OutboxEventPublisher.class), mock(AuditTrailService.class),
                new CurrentActor("service:pricing-service", true), mapper, CLOCK, lookup);
    }

    private static PriceLinesRequest request(PriceLinesRequest.Line line) {
        return new PriceLinesRequest("a".repeat(64), "C", "USD", 12, PRICING_DATE, "Q", "NA", null, null,
                List.of(line));
    }

    private static PriceLinesRequest.Line flat(String product, int quantity) {
        return new PriceLinesRequest.Line(product, quantity, null, null, null);
    }

    private static BigDecimal sumOfNonNetSteps(PriceLinesResponse.Line line) {
        return line.steps().stream()
                .filter(step -> step.getStepType() != WaterfallStepType.NET_PRICE)
                .map(pricingWaterfallStep -> pricingWaterfallStep.getAmount())
                .reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
    }

    private static Tuple step(String description, String amount) {
        return tuple(description, amount);
    }

    private static String plain(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }
}
