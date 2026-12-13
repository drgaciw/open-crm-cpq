package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.contracted.ContractedPriceDto;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.rules.drools.DroolsRulesEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
class PricingExecutionControllerTest {

    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final PriceBookResolutionClient priceBooks = mock(PriceBookResolutionClient.class);
    private final PricingAuditLogRepository audits = mock(PricingAuditLogRepository.class);
    private final ContractedPriceLookup contracts = mock(ContractedPriceLookup.class);
    private static final ObjectMapper DECIMALS = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        PricingExecutionService service = new PricingExecutionService(customers, mock(PricingProductRepository.class),
                mock(RuleSetRepository.class), mock(RuleRepository.class), priceBooks, audits,
                new PricingContextValidator(), new MetricsCalculator(), new ObjectMapper().findAndRegisterModules(),
                mock(DroolsRulesEngine.class));
        service.setContractedPriceLookup(contracts);
        when(customers.findByExternalIdAndDeletedFalse("CUST-001"))
                .thenReturn(Optional.of(Customer.builder().externalId("CUST-001").build()));
        when(priceBooks.resolveBatch("NA", List.of()))
                .thenReturn(ResolveBatchResponse.builder().priceBookId(1L).priceBookCurrency("USD")
                        .entries(Map.of()).build());
        mvc = MockMvcBuilders.standaloneSetup(new PricingExecutionController(service,
                        new PriceOverridePolicy(new com.opencrm.security.CurrentActor("service:test", true)),
                        new PricingAuditViews()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    @ParameterizedTest
    @CsvSource({"1.9, 12", "2, 12.8"})
    void executeRejectsFractionalQuantityOrTermWithoutAudit(String quantity, String term) throws Exception {
        send("/execute", context(quantity, term))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CONTEXT"));
        verifyNoInteractions(audits);
    }

    @ParameterizedTest
    @CsvSource({"1.9, 12", "2, 12.8"})
    void simulateBulkIsolatesFractionalQuantityOrTermFromValidNeighbors(String quantity, String term) throws Exception {
        String body = "{\"contexts\":[%s,%s,%s]}"
                .formatted(context("2", "12"), context(quantity, term), context("3.0", "36.0"));
        send("/simulate/bulk", body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalRequests").value(3))
                .andExpect(jsonPath("$.data.successfulRequests").value(2))
                .andExpect(jsonPath("$.data.failedRequests").value(1))
                .andExpect(jsonPath("$.data.results[0].lineResults[0].quantity").value(2))
                .andExpect(jsonPath("$.data.results[1].success").value(false))
                .andExpect(jsonPath("$.data.results[1].errorMessage").value(startsWith("INVALID_CONTEXT: ")))
                .andExpect(jsonPath("$.data.results[2].lineResults[0].quantity").value(3))
                .andExpect(jsonPath("$.data.results[2].financialMetrics.tcv").value(162.54));
        verifyNoInteractions(audits);
    }

    @ParameterizedTest
    @CsvSource({"2.000, 12.0", "'\"2\"', '\"12\"'"})
    void executeKeepsWholeQuantityAndTermAndFractionalPriceOverride(String quantity, String term) throws Exception {
        send("/execute", context(quantity, term))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lineResults[0].quantity").value(2))
                .andExpect(jsonPath("$.data.lineResults[0].listPrice").value(1.505))
                .andExpect(jsonPath("$.data.financialMetrics.tcv").value(36.12));
    }

    @ParameterizedTest
    @CsvSource({"null, 12", "2, null"})
    void executeStillRejectsNullAndAbsentQuantityOrTerm(String quantity, String term) throws Exception {
        String body = context(quantity, term);
        for (String input : List.of(body, body.replaceFirst("\"(?:quantity|durationInMonths)\":null,", ""))) {
            send("/execute", input)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_CONTEXT"));
        }
        verifyNoInteractions(audits);
    }

    @Test
    void executeKeepsExistingMalformedBodyHandling() throws Exception {
        send("/execute", context("\"not a number\"", "12"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_SERVER_ERROR"));
        verifyNoInteractions(audits);
    }

    @ParameterizedTest
    @CsvSource({"7.125000, 3, 13", "0.004999, 1, 1", "0.005000, 1, 1", "8.330001, 11, 24"})
    void contractedPriceReconcilesAcrossExecutionSimulationBulkAndAudit(
            BigDecimal negotiated, int quantity, int months) throws Exception {
        var asOf = LocalDate.of(2028, 2, 29);
        var contract = new ContractedPriceDto("cp-1", "CUST-001", "SEAT", "USD", negotiated,
                asOf, asOf, "MSA-1", Instant.EPOCH, ContractedPriceApplicationMode.FINAL, List.of());
        when(contracts.find("CUST-001", "SEAT", "USD", asOf)).thenReturn(Optional.of(contract));
        when(priceBooks.resolveBatch("NA", List.of("SEAT"))).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(1L).priceBookCurrency("USD").entries(Map.of("SEAT", ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(BigDecimal.TEN).currency("USD").build())).build());
        String request = """
                {"customerExternalId":"CUST-001","quoteExternalId":"Q-1","durationInMonths":%d,
                 "region":"NA","currency":"USD","pricingDate":"2028-02-29","termStartDate":"2028-03-01",
                 "lineItems":[{"productExternalId":"SEAT","lineItemType":"SUBSCRIPTION","quantity":%d}]}
                """.formatted(months, quantity);

        JsonNode single = data("/simulate", request);
        JsonNode bulk = data("/simulate/bulk", "{\"contexts\":[{},%s]}".formatted(request));
        assertThat(bulk.at("/results/0/success").booleanValue()).isFalse();
        assertThat(bulk.at("/results/0/errorMessage").asText()).startsWith("INVALID_CONTEXT");
        verifyNoInteractions(audits);
        JsonNode executed = data("/execute", request);

        var saved = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(audits).save(saved.capture());
        when(audits.findByQuoteExternalIdOrderByExecutedAtDesc("Q-1")).thenReturn(List.of(saved.getValue()));
        var audit = mvc.perform(get("/api/v1/pricing/audit/Q-1")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        JsonNode reloaded = DECIMALS.readTree(DECIMALS.readTree(audit).at("/data/0/outputSnapshot").asText());
        assertThat(reloaded.at("/financialMetrics").has("estimatedMarginPct")).isFalse();

        // ADR-023 default ACV uses the unrounded term total divided by twelve.
        BigDecimal monthly = negotiated.multiply(BigDecimal.valueOf(quantity));
        BigDecimal term = monthly.multiply(BigDecimal.valueOf(months));
        for (var result : List.of(single, bulk.at("/results/1"), executed, reloaded)) {
            assertThat(result.path("success").booleanValue()).isTrue();
            JsonNode line = result.at("/lineResults/0");
            assertThat(line.path("listPrice").decimalValue()).isEqualByComparingTo("10");
            assertThat(line.at("/contractedPrice/applicationMode").asText()).isEqualTo("FINAL");
            assertThat(line.at("/contractedPrice/unitPrice").decimalValue()).isEqualByComparingTo(negotiated);
            assertThat(line.path("unitPrice").decimalValue()).isEqualByComparingTo(negotiated);
            assertThat(line.path("finalPrice").decimalValue()).isEqualByComparingTo(monthly);
            JsonNode metrics = result.path("financialMetrics");
            assertThat(metrics.required("arr").decimalValue())
                    .isEqualByComparingTo(monthly.multiply(BigDecimal.valueOf(12)).setScale(2, RoundingMode.HALF_UP));
            assertThat(metrics.required("tcv").decimalValue())
                    .isEqualByComparingTo(term.setScale(2, RoundingMode.HALF_UP));
            assertThat(metrics.required("acv").decimalValue())
                    .isEqualByComparingTo(term.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP));
        }
    }

    private JsonNode data(String path, String body) throws Exception {
        var response = send(path, body).andExpect(status().isOk()).andReturn().getResponse();
        return DECIMALS.readTree(response.getContentAsByteArray()).required("data");
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post("/api/v1/pricing" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String context(String quantity, String term) {
        return """
                {"customerExternalId":"CUST-001","durationInMonths":%s,"region":"NA","currency":"USD",
                 "lineItems":[{"productExternalId":"PROD-001","lineItemType":"SUBSCRIPTION",
                               "quantity":%s,"listPriceOverride":1.505}]}
                """.formatted(term, quantity);
    }
}
