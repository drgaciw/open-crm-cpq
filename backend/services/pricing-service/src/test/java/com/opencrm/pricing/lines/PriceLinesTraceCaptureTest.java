package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingContextValidator;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DRG-311 AC1: PriceLines carries the request's configuration hash into the recorded calculation trace. */
@Tag("unit")
@DisplayName("DRG-311 PriceLines records the configuration hash in the trace")
class PriceLinesTraceCaptureTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String HASH = "0123456789abcdef".repeat(4);

    @Test
    void configurationHashReachesTheAuditTrace() throws Exception {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("C-311"))
                .thenReturn(Optional.of(Customer.builder().externalId("C-311").name("Trace").build()));
        PriceBookResolutionClient priceBook = mock(PriceBookResolutionClient.class);
        when(priceBook.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder().priceBookId(42L)
                .priceBookCurrency("USD").entries(Map.of("SKU-1", ProductEntryResolveDto.builder().entryMatched(true)
                        .listPrice(new BigDecimal("12.50")).currency("USD").build())).build());
        PricingAuditLogRepository pricingAudit = mock(PricingAuditLogRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T09:00:00Z"), ZoneOffset.UTC);
        PricingExecutionService execution = new PricingExecutionService(customers,
                mock(PricingProductRepository.class), mock(RuleSetRepository.class), mock(RuleRepository.class),
                priceBook, pricingAudit, new PricingContextValidator(), new MetricsCalculator(), MAPPER,
                mock(DroolsRulesEngine.class));
        execution.setClock(clock);
        PriceLinesTransaction transaction = new PriceLinesTransaction(execution,
                new CurrencyRounding(RoundingMode.HALF_UP), mock(OutboxEventPublisher.class),
                mock(AuditTrailService.class), new CurrentActor("service:pricing-service", true), MAPPER, clock,
                (account, sku, currency, date) -> Optional.empty());

        transaction.price(new PriceLinesRequest(HASH, "C-311", "USD", 12, LocalDate.of(2026, 12, 1), "Q-311", "NA",
                null, null, List.of(new PriceLinesRequest.Line("SKU-1", 2, "SUBSCRIPTION", null, null))));

        ArgumentCaptor<PricingAuditLog> recorded = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(pricingAudit).save(recorded.capture());
        PricingAuditLog audit = recorded.getValue();
        assertThat(audit.getConfigHash()).isEqualTo(HASH);
        assertThat(audit.getPriceBookVersion()).matches("pricebook:42:sha256:[0-9a-f]{64}");
        assertThat(audit.getProcedureVersion()).isEqualTo("ruleset:none");
        assertThat(audit.getTraceStatus()).isEqualTo(TraceStatus.CAPTURED);
        CalculationTrace trace = new CalculationTraceCodec(MAPPER).decode(audit.getCalculationTrace());
        assertThat(trace.configHash()).isEqualTo(HASH);
        assertThat(trace.context().getPricingDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(trace.priceBook().getPriceBookId()).isEqualTo(42L);
    }
}
