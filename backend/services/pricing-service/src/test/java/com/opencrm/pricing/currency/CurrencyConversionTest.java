package com.opencrm.pricing.currency;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CurrencyConversionTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class CurrencyConversionTest {

    private static final String PATH = "/internal/v1/pricing/currency-rates/convert";
    private static final LocalDate AS_OF = LocalDate.of(2026, 3, 31);
    private static final String BODY = """
            {"fromCurrency":"USD","toCurrency":"JPY","asOf":"2026-03-31","amount":19.99}
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, CurrencyConversionController.class, CurrencyConversionService.class,
            CurrencyRateController.class, CurrencyRateService.class, GlobalExceptionHandler.class})
    static class App {
        @Bean Clock clock() { return Clock.systemUTC(); }
        @Bean CurrencyRateRepository rates() { return mock(CurrencyRateRepository.class); }
        @Bean CurrencyConversionPolicy policy() { return mock(CurrencyConversionPolicy.class); }
        @Bean CurrencyRounding rounding() { return new CurrencyRounding(RoundingMode.HALF_UP); }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private CurrencyRateRepository rates;
    @Autowired private CurrencyConversionPolicy policy;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(rates, policy);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @Test
    void requiresInternalInvocationBeforeConsultingRatesOrPolicy() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        for (String token : new String[] {TestTokens.user("admin", "Admin").bearer(),
                TestTokens.service("quote-service").bearer()}) {
            mvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, token)
                    .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(rates, policy);
    }

    @Test
    void missingServerPolicyDeniesEvenAnExplicitRequest() {
        var service = new CurrencyConversionService(new CurrencyRateService(rates),
                new CurrencyRounding(RoundingMode.HALF_UP), Optional.empty());
        assertThatThrownBy(() -> service.convert(new CurrencyConversionService.Request(
                "USD", "JPY", AS_OF, new BigDecimal("19.99"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(rates);
    }

    @Test
    void authorizedAgedRatePinsDirectionVersionDatesAndAgeAtInclusiveEnd() throws Exception {
        stubRate("JPY", "151.25000000", LocalDate.of(2026, 3, 1));
        when(policy.evaluate(any(), any())).thenAnswer(call -> {
            CurrencyConversionService.RatePin pin = call.getArgument(1);
            assertThat(pin.rateAgeDays()).isEqualTo(30);
            return CurrencyConversionPolicy.Decision.ALLOW_AGED;
        });
        convert(BODY).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.amount").value(3023))
                .andExpect(jsonPath("$.data.classification").value("AGED_IN_WINDOW_RATE"))
                .andExpect(jsonPath("$.data.pin.rateId").value(42))
                .andExpect(jsonPath("$.data.pin.rateVersion").value(7))
                .andExpect(jsonPath("$.data.pin.effectiveDate").value("2026-03-01"))
                .andExpect(jsonPath("$.data.pin.asOf").value("2026-03-31"))
                .andExpect(jsonPath("$.data.pin.direction").value("USD->JPY"))
                .andExpect(jsonPath("$.data.pin.rateAgeDays").value(30))
                .andExpect(jsonPath("$.data.pin.rate").value(151.25));
    }

    @Test
    void ageIsClassifiedByPolicyAndMayBlockDespiteCoverage() throws Exception {
        stubRate("JPY", "151.25000000", LocalDate.of(2026, 3, 1));
        when(policy.evaluate(any(), any())).thenReturn(CurrencyConversionPolicy.Decision.REJECT_AGED);
        convert(BODY).andExpect(status().is(422))
                .andExpect(jsonPath("$.errorCode").value("AGED_IN_WINDOW_RATE"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void callerCannotAuthorizeTheirOwnRate() throws Exception {
        stubRate("JPY", "151.25000000", AS_OF);
        when(policy.evaluate(any(), any())).thenReturn(CurrencyConversionPolicy.Decision.DENY);
        convert(BODY.replace("19.99", "19.99,\"authorized\":true,\"rate\":1"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("FX_NOT_AUTHORIZED"));
    }

    @Test
    void directLookupStillReturns404ForTheSameMissingRate() throws Exception {
        mvc.perform(get("/api/v1/pricing/currency-rates").param("from", "USD").param("to", "JPY")
                        .param("asOf", AS_OF.toString())
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("reader", "CPQ.User").bearer()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
        verifyNoInteractions(policy);
    }

    @Test
    void unversionedRateCannotProduceAConversion() throws Exception {
        when(rates.findEffectiveRate("USD", "JPY", AS_OF)).thenReturn(Optional.of(CurrencyRate.builder()
                .id(42L).fromCurrency("USD").toCurrency("JPY").effectiveFrom(AS_OF)
                .rate(new BigDecimal("151.25000000")).build()));
        convert(BODY).andExpect(status().is(422))
                .andExpect(jsonPath("$.errorCode").value("FX_RATE_UNPINNABLE"));
        verifyNoInteractions(policy);
    }

    @Test
    void absentRequiredRateReturns422WithoutInvokingAgePolicy() throws Exception {
        convert(BODY).andExpect(status().is(422))
                .andExpect(jsonPath("$.errorCode").value("FX_RATE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("ABSENT_COVERING_RATE"));
        verifyNoInteractions(policy);
    }

    @Test
    void sameDayKwdUsesThreeDecimals() throws Exception {
        stubRate("KWD", "1.00000000", AS_OF);
        when(policy.evaluate(any(), any())).thenReturn(CurrencyConversionPolicy.Decision.ALLOW);
        convert(BODY.replace("JPY", "KWD").replace("19.99", "12.3456"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.amount").value(12.346))
                .andExpect(jsonPath("$.data.pin.rateAgeDays").value(0))
                .andExpect(jsonPath("$.data.classification").value("IN_WINDOW_RATE"));
    }

    private void stubRate(String to, String rate, LocalDate start) {
        when(rates.findEffectiveRate("USD", to, AS_OF)).thenReturn(Optional.of(CurrencyRate.builder()
                .id(42L).version(7L).fromCurrency("USD").toCurrency(to).effectiveFrom(start)
                .effectiveTo(AS_OF).rate(new BigDecimal(rate)).build()));
    }

    private ResultActions convert(String body) throws Exception {
        return mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.service("quote-service", "Internal.Invoke").bearer()));
    }
}
