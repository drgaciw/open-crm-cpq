package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.event.OutboxEventPublisher;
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
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import com.opencrm.security.CurrentActor;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.common.pricing.RampPriceBasis;
import com.opencrm.pricing.product.ProductType;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.common.exception.BusinessException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** PriceLines steps when a rule really changes the price. */
@Tag("unit")
@DisplayName("DRG-433 PriceLines with the rules engine")
class PriceLinesRealEngineTest {

    /** Line P1 reports its discount amount; line P2 only sets the final price. */
    private static final String DRL = """
            package lines;
            import com.opencrm.pricing.waterfall.PricingLineResult;
            import java.math.BigDecimal;
            rule "Reported discount"
            no-loop true
            when
                $line : PricingLineResult(productExternalId == "P1")
            then
                $line.setDiscountAmount(new BigDecimal("600"));
                $line.setFinalPrice(new BigDecimal("4400"));
            end
            rule "Final price only"
            no-loop true
            when
                $line : PricingLineResult(productExternalId == "P2")
            then
                $line.setFinalPrice(new BigDecimal("180"));
            end
            """;

    @Test
    void ruleChangesAppearAsTheirOwnStep() {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("C"))
                .thenReturn(Optional.of(Customer.builder().externalId("C").name("C").build()));
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        when(ruleSets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(RuleSet.builder().id(1L).name("rules").build()));
        RuleRepository rules = mock(RuleRepository.class);
        when(rules.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(any(), any()))
                .thenReturn(List.of(Rule.builder().id(1L).name("line rules").priority(1).content(DRL).build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        ProductEntryResolveDto hundred = ProductEntryResolveDto.builder()
                .entryMatched(true).listPrice(new BigDecimal("100")).currency("USD").build();
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency("USD").entries(Map.of("P1", hundred, "P2", hundred)).build());
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T10:15:30Z"), ZoneOffset.UTC);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        PricingExecutionService execution = new PricingExecutionService(customers,
                mock(PricingProductRepository.class), ruleSets, rules, books, mock(PricingAuditLogRepository.class),
                new PricingContextValidator(), new MetricsCalculator(), mapper,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        execution.setClock(clock);
        PriceLinesTransaction transaction = new PriceLinesTransaction(execution,
                new CurrencyRounding(RoundingMode.HALF_UP), mock(OutboxEventPublisher.class),
                mock(AuditTrailService.class), new CurrentActor("service:pricing-service", true), mapper, clock,
                (account, sku, currency, date) -> Optional.empty());

        PriceLinesResponse response = transaction.price(new PriceLinesRequest("a".repeat(64), "C", "USD", 12,
                LocalDate.of(2026, 12, 1), "Q", "NA", null, null, List.of(
                new PriceLinesRequest.Line("P1", 50, null, null, null),
                new PriceLinesRequest.Line("P2", 2, null, null, null))));

        assertThat(response.lines().get(0).steps()).extracting(PricingWaterfallStep::getDescription,
                        step -> step.getAmount().stripTrailingZeros().toPlainString())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("List price x quantity", "5000"),
                        org.assertj.core.groups.Tuple.tuple("Discount", "-600"),
                        org.assertj.core.groups.Tuple.tuple("Net price", "4400"));
        assertThat(response.lines().get(1).steps()).extracting(PricingWaterfallStep::getDescription,
                        step -> step.getAmount().stripTrailingZeros().toPlainString())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("List price x quantity", "200"),
                        org.assertj.core.groups.Tuple.tuple("Rule adjustment", "-20"),
                        org.assertj.core.groups.Tuple.tuple("Net price", "180"));
        assertThat(response.total().amount()).isEqualByComparingTo("4580");
    }

    @Test
    void theCurrencyCheckedIsThatOfThePricesThisExecutionResolved() {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("C"))
                .thenReturn(Optional.of(Customer.builder().externalId("C").name("C").build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        // The USD entry has gone: execute falls back to a catalog price in another currency.
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder().build());
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(PricingProduct.builder()
                .externalId("P1").currency("EUR").listPrice(new BigDecimal("90")).build()));
        PricingAuditLogRepository pricingAudit = mock(PricingAuditLogRepository.class);
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        AuditTrailService audit = mock(AuditTrailService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T10:15:30Z"), ZoneOffset.UTC);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        PricingExecutionService execution = new PricingExecutionService(customers, products,
                mock(RuleSetRepository.class), mock(RuleRepository.class), books, pricingAudit,
                new PricingContextValidator(), new MetricsCalculator(), mapper, mock(DroolsRulesEngine.class));
        execution.setClock(clock);
        PriceLinesTransaction transaction = new PriceLinesTransaction(execution,
                new CurrencyRounding(RoundingMode.HALF_UP), publisher, audit,
                new CurrentActor("service:pricing-service", true), mapper, clock,
                (account, sku, currency, date) -> Optional.empty());

        assertThatThrownBy(() -> transaction.price(new PriceLinesRequest("a".repeat(64), "C", "USD", 12,
                LocalDate.of(2026, 12, 1), "Q", "NA", null, null,
                List.of(new PriceLinesRequest.Line("P1", 1, null, null, null)))))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("PRICE_LINES_CURRENCY_MISMATCH"));

        verify(books, times(1)).resolveBatch(any(), any());
        verifyNoInteractions(pricingAudit, publisher, audit);
    }

    @Test
    void eachRampLinesRunningTotalCountsOnlyThatLine() {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("C"))
                .thenReturn(Optional.of(Customer.builder().externalId("C").name("C").build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency("USD").entries(Map.of("P1", entry("100"), "P2", entry("200"))).build());
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(seat("P1"), seat("P2")));
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T10:15:30Z"), ZoneOffset.UTC);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        PricingExecutionService execution = new PricingExecutionService(customers, products,
                mock(RuleSetRepository.class), mock(RuleRepository.class), books,
                mock(PricingAuditLogRepository.class), new PricingContextValidator(), new MetricsCalculator(), mapper,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        execution.setClock(clock);
        execution.setRampEnabled(true);
        PriceLinesTransaction transaction = new PriceLinesTransaction(execution,
                new CurrencyRounding(RoundingMode.HALF_UP), mock(OutboxEventPublisher.class),
                mock(AuditTrailService.class), new CurrentActor("service:pricing-service", true), mapper, clock,
                (account, sku, currency, date) -> Optional.empty());
        List<RampStep> year = List.of(RampStep.builder().sequence(1).startMonth(1).months(12).quantity(1)
                .priceBasis(RampPriceBasis.DISCOUNT_FRACTION).discountFraction(BigDecimal.ZERO).build());

        PriceLinesResponse response = transaction.price(new PriceLinesRequest("a".repeat(64), "C", "USD", 12,
                LocalDate.of(2026, 12, 1), "Q", "NA", null, null, List.of(
                new PriceLinesRequest.Line("P1", 1, "SAAS_SEAT_NAMED", "MONTHLY", year),
                new PriceLinesRequest.Line("P2", 1, "SAAS_SEAT_NAMED", "MONTHLY", year))));

        assertThat(response.lines()).extracting(line -> line.steps().getLast().getRunningTotal()
                        .stripTrailingZeros().toPlainString())
                .containsExactly("1200", "2400");
    }

    private static ProductEntryResolveDto entry(String listPrice) {
        return ProductEntryResolveDto.builder().entryMatched(true)
                .listPrice(new BigDecimal(listPrice)).currency("USD").build();
    }

    private static PricingProduct seat(String externalId) {
        return PricingProduct.builder().externalId(externalId).currency("USD")
                .productType(ProductType.SAAS_SEAT_NAMED).build();
    }
}
