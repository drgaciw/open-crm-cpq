package com.opencrm.pricing.optimization;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Request binding through Boot's auto-configured message converters. Only the service, which audits, is a mock. */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PriceOptimizationRequestBindingTest.App.class)
@DisplayName("price optimization request: no silent coercion of dates or whole numbers")
class PriceOptimizationRequestBindingTest {

    /** Not a stereotype, so component scanning elsewhere never picks it up. */
    @ImportAutoConfiguration({JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class,
            WebMvcAutoConfiguration.class})
    @Import({PriceOptimizationController.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        PriceOptimizationService priceOptimizationService() {
            return mock(PriceOptimizationService.class);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private PriceOptimizationService service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"20000", "[2026,12,1]", "[]", "{}", "true", "\"2026-12-01T23:00:00Z\"",
            "\"2026-12-01T23:00:00\"", "\"2026-02-30\"", "\"\"", "\"  \""})
    void aPricingDateThatIsNotAnIsoDateStringIsMalformed(String pricingDate) throws Exception {
        assertMalformed(body("12", pricingDate, "3"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.9", "0.5"})
    void aFractionalQuantityIsMalformed(String quantity) throws Exception {
        assertMalformed(body("12", "\"2026-12-01\"", quantity));
    }

    @ParameterizedTest
    @ValueSource(strings = {"12.9", "0.5"})
    void aFractionalDurationIsMalformed(String duration) throws Exception {
        assertMalformed(body(duration, "\"2026-12-01\"", "3"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"quoteExternalId\":null,\"region\":null,\"subscriptionType\":null"})
    void validValuesWithOptionalFieldsOmittedOrNullAreAccepted(String optional) throws Exception {
        send("""
                {"customerExternalId":"C","currency":"USD","durationInMonths":12,"pricingDate":"2026-12-01"%s,
                 "lines":[{"productExternalId":"P1","quantity":3}]}
                """.formatted(optional)).andExpect(status().isOk());

        ArgumentCaptor<PriceOptimizationRequest> request = ArgumentCaptor.forClass(PriceOptimizationRequest.class);
        verify(service).optimize(request.capture());
        assertThat(request.getValue()).isEqualTo(new PriceOptimizationRequest("C", "USD", 12,
                LocalDate.of(2026, 12, 1), null, null, null,
                List.of(new PriceOptimizationRequest.Line("P1", 3, null, null))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"pricingDate", "durationInMonths", "quantity"})
    void anExplicitNullRequiredValueIsStillRefused(String field) throws Exception {
        send(body(field.equals("durationInMonths") ? "null" : "12",
                field.equals("pricingDate") ? "null" : "\"2026-12-01\"",
                field.equals("quantity") ? "null" : "3"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        verifyNoInteractions(service);
    }

    private void assertMalformed(String body) throws Exception {
        send(body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));
        verifyNoInteractions(service);
    }

    private ResultActions send(String body) throws Exception {
        return mvc.perform(post(PriceOptimizationController.PATH).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String body(String duration, String pricingDate, String quantity) {
        return """
                {"customerExternalId":"C","currency":"USD","durationInMonths":%s,"pricingDate":%s,
                 "lines":[{"productExternalId":"P1","quantity":%s}]}
                """.formatted(duration, pricingDate, quantity);
    }
}
