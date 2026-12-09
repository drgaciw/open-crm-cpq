package com.opencrm.approval.amendment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.domain.PolicyThreshold;
import com.opencrm.approval.domain.ThresholdType;
import com.opencrm.approval.repository.CommercialPolicyRepository;
import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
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
                "dealType": "NEW",
                "startDate": "2026-09-01",
                "subscriptionEffectiveDate": "2026-05-01",
                "createdAt": "2026-06-01T00:00:00Z",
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

    private static final String AMENDMENT = """
            {
              "success": true,
              "data": {
                "id": 42,
                "tenantId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                "currency": "USD",
                "version": 3,
                "dealType": "AMENDMENT",
                "arr": "12000.00",
                "targetSubscriptionNumber": "SUB-9",
                "observedRevision": 4,
                "startDate": "2026-09-01",
                "subscriptionEffectiveDate": "2026-08-01",
                "createdAt": "2026-06-01T00:00:00Z",
                "lineItems": [
                  {"listPrice": "10", "unitPrice": "10", "discountRate": "0", "discountAmount": "0"}
                ]
              }
            }
            """;

    private static final String SCHEDULE = """
            {"success": true, "data": {"activeArr": "10000.00", "commercialRevision": 4}}
            """;

    @Test
    @DisplayName("a non-amendment quote does not treat absolute ARR as a delta")
    void absoluteArrIsNotADelta() {
        HttpAmendmentQuoteFactsSource source = source();
        AmendmentQuoteFacts facts = source.toFacts(QUOTE, new BigDecimal("1000"), Oq17Derivation.Baseline.notApplicable());

        assertThat(facts.overrideTriggered()).isTrue();
        assertThat(facts.backdatingTriggered()).isTrue();
        assertThat(facts.arrDelta()).isNull();
        assertThat(facts.arrDeltaUnknown()).isFalse();
        assertThat(facts.financeThresholdAmount()).isEqualByComparingTo("1000");
    }

    @Test
    @DisplayName("ARR delta is quote ARR minus the schedule ARR at the observed revision")
    void computesArrDeltaFromQuoteAndSchedule() {
        Servers servers = servers();
        servers.quotes().expect(requestTo("http://quote.test/api/v1/quotes/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(AMENDMENT, MediaType.APPLICATION_JSON));
        servers.schedules().expect(requestTo("http://cam.test/api/v1/subscriptions/by-number/SUB-9/ramp-schedule"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(SCHEDULE, MediaType.APPLICATION_JSON));

        AmendmentQuoteFacts facts = servers.source().find("42").orElseThrow();

        assertThat(facts.arrDelta()).isEqualByComparingTo("2000.00");
        assertThat(facts.arrDeltaUnknown()).isFalse();
        servers.quotes().verify();
        servers.schedules().verify();
    }

    @Test
    @DisplayName("a missing schedule fails closed as ARR_DELTA_UNKNOWN")
    void missingScheduleIsUnknown() {
        AmendmentQuoteFacts facts = source().toFacts(
                AMENDMENT, null, Oq17Derivation.Baseline.unknown());
        assertThat(facts.arrDelta()).isNull();
        assertThat(facts.arrDeltaUnknown()).isTrue();
    }

    @Test
    @DisplayName("DRG-1038: a revision mismatch between quote observedRevision and live schedule commercialRevision produces ARR_DELTA_UNKNOWN")
    void revisionMismatchFailsClosedAsArrDeltaUnknown() {
        Servers servers = servers();
        servers.quotes().expect(requestTo("http://quote.test/api/v1/quotes/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(AMENDMENT, MediaType.APPLICATION_JSON));
        String mismatchedSchedule = """
                {"success": true, "data": {"activeArr": "10000.00", "commercialRevision": 5}}
                """;
        servers.schedules().expect(requestTo("http://cam.test/api/v1/subscriptions/by-number/SUB-9/ramp-schedule"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(mismatchedSchedule, MediaType.APPLICATION_JSON));

        AmendmentQuoteFacts facts = servers.source().find("42").orElseThrow();

        assertThat(facts.arrDelta()).isNull();
        assertThat(facts.arrDeltaUnknown()).isTrue();
        servers.quotes().verify();
        servers.schedules().verify();
    }

    @Test
    @DisplayName("DRG-1009: extracts customerExternalId (falling back to accountId) into AmendmentQuoteFacts.accountId")
    void extractsAccountIdFromCustomerExternalIdWithFallback() {
        String withCustomerExternalId = """
                {"success":true,"data":{"id":42,"tenantId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                "customerExternalId":"acct-primary","accountId":"acct-secondary","currency":"USD","version":3,
                "dealType":"NEW","startDate":"2026-09-01","createdAt":"2026-06-01T00:00:00Z","lineItems":[]}}
                """;
        AmendmentQuoteFacts primary = source().toFacts(
                withCustomerExternalId, BigDecimal.TEN, Oq17Derivation.Baseline.notApplicable());
        assertThat(primary.accountId()).isEqualTo("acct-primary");

        String withAccountIdFallback = """
                {"success":true,"data":{"id":42,"tenantId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                "accountId":"acct-fallback","currency":"USD","version":3,
                "dealType":"NEW","startDate":"2026-09-01","createdAt":"2026-06-01T00:00:00Z","lineItems":[]}}
                """;
        AmendmentQuoteFacts fallback = source().toFacts(
                withAccountIdFallback, BigDecimal.TEN, Oq17Derivation.Baseline.notApplicable());
        assertThat(fallback.accountId()).isEqualTo("acct-fallback");

        AmendmentQuoteFacts absent = source().toFacts(
                QUOTE, BigDecimal.TEN, Oq17Derivation.Baseline.notApplicable());
        assertThat(absent.accountId()).isNull();
    }

    @Test
    @DisplayName("an amendment quote with no lines or no dates is 422")
    void incompleteAmendmentFailsClosed() {
        assertIncomplete("""
                {"success":true,"data":{"dealType":"AMENDMENT","arr":"1","targetSubscriptionNumber":"SUB-9",
                "observedRevision":4,"createdAt":"2026-06-01T00:00:00Z","startDate":"2026-09-01","lineItems":[]}}
                """);
        assertIncomplete("""
                {"success":true,"data":{"dealType":"AMENDMENT","arr":"1","targetSubscriptionNumber":"SUB-9",
                "observedRevision":4,"lineItems":[{"listPrice":"10","unitPrice":"10"}]}}
                """);
    }

    @Test
    @DisplayName("a quote read error or timeout is 502")
    void quoteReadErrorIsBadGateway() {
        Servers error = servers();
        error.quotes().expect(requestTo("http://quote.test/api/v1/quotes/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatThrownBy(() -> error.source().find("42"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException failure = (BusinessException) ex;
                    assertThat(failure.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(failure.getErrorCode()).isEqualTo("QUOTE_READ_FAILED");
                });

        Servers timeout = servers();
        timeout.quotes().expect(requestTo("http://quote.test/api/v1/quotes/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withException(new SocketTimeoutException("read timed out")));
        assertThatThrownBy(() -> timeout.source().find("42"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    @DisplayName("backdating uses the start date when the subscription effective date is absent")
    void backdatingFallsBackToStartDate() {
        Oq17Derivation.Snapshot snapshot = new Oq17Derivation.Snapshot(
                "t", "USD", 1L, "NEW", null, null, null,
                LocalDate.parse("2026-01-01"), null, Instant.parse("2026-06-01T00:00:00Z"), List.of());
        assertThat(Oq17Derivation.backdatingTriggered(snapshot)).isTrue();
        assertThat(Oq17Derivation.amendment(snapshot)).isFalse();
    }

    private static void assertIncomplete(String body) {
        assertThatThrownBy(() -> source().toFacts(body, null, Oq17Derivation.Baseline.unknown()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException failure = (BusinessException) ex;
                    assertThat(failure.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(failure.getErrorCode()).isEqualTo(AmendmentApprovalService.AMENDMENT_FACTS_INCOMPLETE);
                });
    }

    private static HttpAmendmentQuoteFactsSource source() {
        CommercialPolicyRepository repository = mock(CommercialPolicyRepository.class);
        when(repository.findByStatusAndDeletedFalse(PolicyStatus.ACTIVE)).thenReturn(List.of(policy(new BigDecimal("250"))));
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        return new HttpAmendmentQuoteFactsSource(
                RestClient.builder().baseUrl("http://quote.test").build(),
                RestClient.builder().baseUrl("http://cam.test").build(),
                repository,
                mapper);
    }

    private static Servers servers() {
        RestClient.Builder quotes = RestClient.builder().baseUrl("http://quote.test");
        RestClient.Builder schedules = RestClient.builder().baseUrl("http://cam.test");
        MockRestServiceServer quoteServer = MockRestServiceServer.bindTo(quotes).build();
        MockRestServiceServer scheduleServer = MockRestServiceServer.bindTo(schedules).build();
        CommercialPolicyRepository repository = mock(CommercialPolicyRepository.class);
        when(repository.findByStatusAndDeletedFalse(PolicyStatus.ACTIVE)).thenReturn(List.of());
        HttpAmendmentQuoteFactsSource source = new HttpAmendmentQuoteFactsSource(
                quotes.build(),
                schedules.build(),
                repository,
                new ObjectMapper().registerModule(new JavaTimeModule()));
        return new Servers(source, quoteServer, scheduleServer);
    }

    private static CommercialPolicy policy(BigDecimal limit) {
        CommercialPolicy policy = CommercialPolicy.builder().name("finance").status(PolicyStatus.ACTIVE).build();
        policy.addThreshold(PolicyThreshold.builder()
                .thresholdType(ThresholdType.NON_STANDARD_CLAUSE)
                .clauseCode("OQ17_FINANCE_ARR_DELTA")
                .limitValue(limit)
                .build());
        return policy;
    }

    private record Servers(
            HttpAmendmentQuoteFactsSource source,
            MockRestServiceServer quotes,
            MockRestServiceServer schedules) {
    }
}
