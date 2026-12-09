package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.startsWith;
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
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        PricingExecutionService service = new PricingExecutionService(customers, mock(PricingProductRepository.class),
                mock(RuleSetRepository.class), mock(RuleRepository.class), priceBooks, audits,
                new PricingContextValidator(), new MetricsCalculator(), new ObjectMapper().findAndRegisterModules(),
                mock(DroolsRulesEngine.class));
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
