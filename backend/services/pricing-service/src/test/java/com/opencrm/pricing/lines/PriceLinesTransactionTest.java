package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.LinesPricedEvent;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingContextValidator;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PriceLines over the real execution service, driven by the recorded execute fixtures. */
@Tag("unit")
@DisplayName("DRG-433 PriceLines")
class PriceLinesTransactionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String HASH = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-12-02T10:15:30Z");

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"01-list-price-baseline.json", "02-multi-line-override.json",
            "04-evaluate-mapped-happy-path.json"})
    void returnsReconcilingStepsAndFinalMoneyPerLineAndRecordsThem(String fixture) throws Exception {
        JsonNode root = fixture(fixture);
        JsonNode input = root.get("request");
        JsonNode customerNode = root.get("stubs").get("customer");

        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse(customerNode.get("externalId").asText()))
                .thenReturn(Optional.of(Customer.builder()
                        .externalId(customerNode.get("externalId").asText())
                        .name(customerNode.get("name").asText())
                        .region(CustomerRegion.valueOf(customerNode.get("region").asText()))
                        .churnScore(customerNode.get("churnScore").asInt())
                        .build()));
        // PriceLines takes no price override, so every product gets a price book entry.
        Map<String, ProductEntryResolveDto> entries = new HashMap<>();
        List<PriceLinesRequest.Line> lines = new ArrayList<>();
        for (JsonNode line : input.get("lineItems")) {
            String product = line.get("productExternalId").asText();
            entries.put(product, ProductEntryResolveDto.builder().entryMatched(true)
                    .listPrice(new BigDecimal("33.335")).currency("USD").build());
            lines.add(new PriceLinesRequest.Line(product, line.get("quantity").asInt(),
                    line.path("lineItemType").asText(null), null, null));
        }
        PriceBookResolutionClient priceBook = mock(PriceBookResolutionClient.class);
        when(priceBook.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(1L).priceBookCurrency("USD").entries(entries).build());
        RuleSetRepository ruleSets = mock(RuleSetRepository.class);
        PricingAuditLogRepository pricingAudit = mock(PricingAuditLogRepository.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        PricingExecutionService execution = new PricingExecutionService(customers,
                mock(PricingProductRepository.class), ruleSets, mock(RuleRepository.class), priceBook,
                pricingAudit, new PricingContextValidator(), new MetricsCalculator(), MAPPER,
                mock(DroolsRulesEngine.class));
        execution.setClock(clock);
        OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
        AuditTrailService audit = mock(AuditTrailService.class);
        PriceLinesTransaction transaction = new PriceLinesTransaction(execution,
                new CurrencyRounding(RoundingMode.HALF_UP), publisher, audit,
                new CurrentActor("service:pricing-service", true), MAPPER, clock,
                (_, _, _, _) -> Optional.empty());

        PriceLinesResponse response = transaction.price(new PriceLinesRequest(HASH,
                customerNode.get("externalId").asText(), "USD", input.get("durationInMonths").asInt(),
                LocalDate.of(2026, 3, 15), input.path("quoteExternalId").asText(null),
                input.path("region").asText(null), null, null, lines));

        assertThat(response.configurationHash()).isEqualTo(HASH);
        assertThat(response.lines()).hasSameSizeAs(lines).allSatisfy(line -> {
            List<PricingWaterfallStep> steps = line.steps();
            assertThat(steps.getFirst().getStepType()).isEqualTo(WaterfallStepType.LIST_PRICE);
            assertThat(steps.getLast().getStepType()).isEqualTo(WaterfallStepType.NET_PRICE);
            BigDecimal summed = steps.subList(0, steps.size() - 1).stream()
                    .map(step -> step.getAmount()).reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
            assertThat(summed).isEqualByComparingTo(steps.getLast().getAmount());
            assertThat(line.finalPrice().amount())
                    .isEqualTo(steps.getLast().getAmount().setScale(2, RoundingMode.HALF_UP));
            assertThat(line.finalPrice().currency()).isEqualTo("USD");
            assertThat(steps).allSatisfy(step -> assertThat(step.getLineIndex()).isEqualTo(line.lineIndex()));
        });
        assertThat(response.total().amount()).isEqualByComparingTo(response.lines().stream()
                .map(line -> line.finalPrice().amount()).reduce(BigDecimal.ZERO, (left, right) -> left.add(right)));

        // the requested date, not today, selects the rule set, and it is in the recorded input
        verify(ruleSets).findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), eq(LocalDate.of(2026, 3, 15)));
        ArgumentCaptor<PricingAuditLog> recorded = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(pricingAudit).save(recorded.capture());
        assertThat(recorded.getValue().getInputSnapshot()).contains("\"pricingDate\":\"2026-03-15\"");

        ArgumentCaptor<LinesPricedEvent> event = ArgumentCaptor.forClass(LinesPricedEvent.class);
        verify(publisher).publish(eq("PricedLines"), eq(response.pricingId()),
                eq(EventContractRegistry.LINES_PRICED_V1), event.capture(), any());
        assertThat(event.getValue().getTotalAmount()).isEqualByComparingTo(response.total().amount());
        assertThat(event.getValue().getLines()).hasSameSizeAs(lines);

        ArgumentCaptor<AppendAuditEntryCommand> entry = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(audit).append(entry.capture());
        assertThat(entry.getValue().aggregateId()).isEqualTo(response.pricingId());
        assertThat(entry.getValue().action()).isEqualTo("LinesPriced");
        assertThat(entry.getValue().principal()).isEqualTo("service:pricing-service");
        assertThat(MAPPER.readTree(entry.getValue().details()).get("lines").get(0).get("steps")).isNotEmpty();
    }

    private static JsonNode fixture(String name) throws Exception {
        try (InputStream in = PriceLinesTransactionTest.class.getResourceAsStream("/fixtures/pricing/execute/" + name)) {
            return MAPPER.readTree(in);
        }
    }
}
