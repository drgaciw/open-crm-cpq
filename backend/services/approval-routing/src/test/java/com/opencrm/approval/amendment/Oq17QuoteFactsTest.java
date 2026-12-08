package com.opencrm.approval.amendment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.domain.PolicyThreshold;
import com.opencrm.approval.domain.ThresholdType;
import com.opencrm.approval.repository.CommercialPolicyRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
@DisplayName("OQ17 facts from the persisted quote and policy")
class Oq17QuoteFactsTest {

    private static final String QUOTE = """
            {
              "success": true,
              "data": {
                "id": 42,
                "tenantId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                "currency": "USD",
                "version": 3,
                "arr": "80000.00",
                "startDate": "2026-09-01",
                "subscriptionEffectiveDate": "2026-05-01",
                "createdAt": "2026-06-01T00:00:00Z",
                "overrideTriggered": false,
                "lineItems": [
                  {
                    "listPrice": "100.00",
                    "unitPrice": "80.00",
                    "discountRate": "0",
                    "discountAmount": "0",
                    "pricingExplanationCode": "PRICE_OVERRIDE"
                  }
                ]
              }
            }
            """;

    @Test
    @DisplayName("a manual override and an earlier effective date come from the quote, and absolute ARR is not a delta")
    void derivesTriggersFromTheQuotePayload() {
        HttpAmendmentQuoteFactsSource source = source(List.of());
        AmendmentQuoteFacts facts = source.toFacts(QUOTE, new BigDecimal("1000"));

        assertThat(facts.tenantId()).isEqualTo("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        assertThat(facts.currency()).isEqualTo("USD");
        assertThat(facts.quoteVersion()).isEqualTo("3");
        assertThat(facts.overrideTriggered()).isTrue();
        assertThat(facts.backdatingTriggered()).isTrue();
        assertThat(facts.arrDelta()).isNull();
        assertThat(facts.financeThresholdAmount()).isEqualByComparingTo("1000");
    }

    @Test
    @DisplayName("the finance amount is the smallest non-negative OQ17 policy clause, and a missing quote is empty")
    void policyThresholdAndMissingQuote() {
        CommercialPolicy loose = policy(new BigDecimal("5000"));
        CommercialPolicy strict = policy(new BigDecimal("250"));
        CommercialPolicy negative = policy(new BigDecimal("-1"));
        CommercialPolicyRepository policies = mock(CommercialPolicyRepository.class);
        when(policies.findByStatusAndDeletedFalse(PolicyStatus.ACTIVE)).thenReturn(List.of(loose, strict, negative));

        RestClient.Builder builder = RestClient.builder().baseUrl("http://quote.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpAmendmentQuoteFactsSource source = new HttpAmendmentQuoteFactsSource(
                builder.build(), policies, new ObjectMapper().registerModule(new JavaTimeModule()));

        server.expect(requestTo("http://quote.test/api/v1/quotes/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(QUOTE, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://quote.test/api/v1/quotes/99"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(org.springframework.http.HttpStatus.NOT_FOUND));

        AmendmentQuoteFacts facts = source.find("42").orElseThrow();
        assertThat(facts.financeThresholdAmount()).isEqualByComparingTo("250");
        assertThat(facts.overrideTriggered()).isTrue();
        assertThat(source.find("99")).isEmpty();
        server.verify();
    }

    @Test
    @DisplayName("backdating uses the start date when the subscription effective date is absent")
    void backdatingFallsBackToStartDate() {
        Oq17Derivation.Snapshot snapshot = new Oq17Derivation.Snapshot(
                "t", "USD", 1L, LocalDate.parse("2026-01-01"), null,
                Instant.parse("2026-06-01T00:00:00Z"), null, List.of());
        assertThat(Oq17Derivation.backdatingTriggered(snapshot)).isTrue();
        assertThat(Oq17Derivation.overrideTriggered(snapshot)).isFalse();
    }

    private static HttpAmendmentQuoteFactsSource source(List<CommercialPolicy> policies) {
        CommercialPolicyRepository repository = mock(CommercialPolicyRepository.class);
        when(repository.findByStatusAndDeletedFalse(PolicyStatus.ACTIVE)).thenReturn(policies);
        return new HttpAmendmentQuoteFactsSource(
                RestClient.builder().baseUrl("http://quote.test").build(),
                repository,
                new ObjectMapper().registerModule(new JavaTimeModule()));
    }

    private static CommercialPolicy policy(BigDecimal limit) {
        CommercialPolicy policy = CommercialPolicy.builder()
                .name("finance")
                .status(PolicyStatus.ACTIVE)
                .build();
        policy.addThreshold(PolicyThreshold.builder()
                .thresholdType(ThresholdType.NON_STANDARD_CLAUSE)
                .clauseCode("OQ17_FINANCE_ARR_DELTA")
                .limitValue(limit)
                .build());
        return policy;
    }
}
