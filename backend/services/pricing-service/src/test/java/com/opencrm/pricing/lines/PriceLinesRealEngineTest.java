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
                mock(AuditTrailService.class), new CurrentActor("service:pricing-service", true), mapper, clock);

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
}
