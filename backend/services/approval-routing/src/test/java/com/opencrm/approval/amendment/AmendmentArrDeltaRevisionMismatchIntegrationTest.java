package com.opencrm.approval.amendment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.approval.ApprovalRoutingApplication;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.domain.PolicyThreshold;
import com.opencrm.approval.domain.ThresholdType;
import com.opencrm.approval.repository.CommercialPolicyRepository;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * DRG-1038: pins what is persisted when the amendment quote's {@code observedRevision} does not match the
 * subscription schedule's {@code commercialRevision}.
 *
 * <p>Unit tests ({@code Oq17QuoteFactsTest}, {@code AmendmentApprovalServiceTest}) pin the derivation and the
 * routing decision. This test runs the real {@link HttpAmendmentQuoteFactsSource} parsing (quote and schedule
 * served by {@link MockRestServiceServer}) into the real {@link AmendmentApprovalService} on PostgreSQL 16, and
 * checks the stored {@code approval_requests} row. A mismatch fails closed as {@code ARR_DELTA_UNKNOWN}, even
 * when the stale delta would have been under the finance threshold, in either direction of the mismatch.</p>
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = {
        ApprovalRoutingApplication.class,
        AmendmentArrDeltaRevisionMismatchIntegrationTest.FactsConfig.class
}, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.security.mode=dev",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.jev.enabled=false",
        "opencrm.jev.discount-tier-shadow.enabled=false"
})
@DisplayName("DRG-1038: ARR_DELTA_UNKNOWN on amendment revision mismatch (PostgreSQL 16)")
class AmendmentArrDeltaRevisionMismatchIntegrationTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final BigDecimal FINANCE_THRESHOLD = new BigDecimal("5000");
    private static final long OBSERVED_REVISION = 4L;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=approval");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "4");
    }

    @Autowired
    private AmendmentApprovalService service;

    @Autowired
    private SwitchableFacts facts;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        facts.delegate = null;
    }

    @Test
    @DisplayName("matching revision under threshold routes nothing; a newer or older schedule revision persists PENDING DEAL_DESK ARR_DELTA_UNKNOWN")
    void revisionMismatchPersistsArrDeltaUnknown() {
        String quoteId = "4201";
        String seller = TestTokens.oidOf("seller-1038");

        // 1. Control: schedule at the observed revision. Delta 12000 - 10000 = 2000 is under 5000, so no row.
        EvaluateAndSubmitResponse matching = evaluate(quoteId, seller, quote(quoteId, "12000.00", false),
                schedule("10000.00", OBSERVED_REVISION));
        assertThat(matching.approvalRequired()).isFalse();
        assertThat(matching.breachTypes()).isEmpty();
        assertThat(rowCount(quoteId)).isZero();

        // 2. The schedule moved on (revision 5). Same ARR numbers, but the delta is not formed: fail closed.
        EvaluateAndSubmitResponse newer = evaluate(quoteId, seller, quote(quoteId, "12000.00", false),
                schedule("10000.00", OBSERVED_REVISION + 1));
        assertThat(newer.approvalRequired()).isTrue();
        assertThat(newer.breachTypes()).containsExactly(AmendmentApprovalService.BREACH_ARR_UNKNOWN);
        assertThat(newer.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_DEAL_DESK);
        assertThat(newer.status()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(newer.supersededCount()).isZero();
        assertStoredRow(newer.approvalId(), "PENDING", "DEAL_DESK", "ARR_DELTA_UNKNOWN");

        // 3. A schedule behind the quote (revision 3) is a mismatch too. The earlier PENDING row is superseded.
        EvaluateAndSubmitResponse older = evaluate(quoteId, seller, quote(quoteId, "12000.00", false),
                schedule("10000.00", OBSERVED_REVISION - 1));
        assertThat(older.approvalRequired()).isTrue();
        assertThat(older.breachTypes()).containsExactly(AmendmentApprovalService.BREACH_ARR_UNKNOWN);
        assertThat(older.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_DEAL_DESK);
        assertThat(older.supersededCount()).isEqualTo(1);
        assertStoredRow(older.approvalId(), "PENDING", "DEAL_DESK", "ARR_DELTA_UNKNOWN");
        assertThat(status(newer.approvalId())).isEqualTo("SUPERSEDED");

        // 4. Control: back at the observed revision with a delta of 6000, over 5000. The delta is computed again.
        EvaluateAndSubmitResponse overThreshold = evaluate(quoteId, seller, quote(quoteId, "12000.00", false),
                schedule("6000.00", OBSERVED_REVISION));
        assertThat(overThreshold.approvalRequired()).isTrue();
        assertThat(overThreshold.breachTypes()).containsExactly(AmendmentApprovalService.BREACH_ARR_DELTA);
        assertThat(overThreshold.supersededCount()).isEqualTo(1);
        assertStoredRow(overThreshold.approvalId(), "PENDING", "DEAL_DESK", "ARR_DELTA_ABOVE_THRESHOLD");
        assertThat(status(older.approvalId())).isEqualTo("SUPERSEDED");
    }

    @Test
    @DisplayName("a revision mismatch next to a price override keeps ARR_DELTA_UNKNOWN and the SALES_VP tier governs")
    void revisionMismatchWithOverrideKeepsUnknownBreach() {
        String quoteId = "4202";
        EvaluateAndSubmitResponse response = evaluate(quoteId, TestTokens.oidOf("seller-1038-ovr"),
                quote(quoteId, "12000.00", true), schedule("10000.00", OBSERVED_REVISION + 1));

        assertThat(response.approvalRequired()).isTrue();
        assertThat(response.breachTypes()).containsExactly(
                AmendmentApprovalService.BREACH_OVERRIDE, AmendmentApprovalService.BREACH_ARR_UNKNOWN);
        assertThat(response.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_SALES_VP);
        assertStoredRow(response.approvalId(), "PENDING", "SALES_VP", "OVERRIDE,ARR_DELTA_UNKNOWN");
    }

    private EvaluateAndSubmitResponse evaluate(String quoteId, String seller, String quoteBody, String scheduleBody) {
        RestClient.Builder quotes = RestClient.builder().baseUrl("http://quote.test");
        RestClient.Builder schedules = RestClient.builder().baseUrl("http://cam.test");
        MockRestServiceServer quoteServer = MockRestServiceServer.bindTo(quotes).build();
        MockRestServiceServer scheduleServer = MockRestServiceServer.bindTo(schedules).build();
        quoteServer.expect(requestTo("http://quote.test/api/v1/quotes/" + quoteId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(quoteBody, MediaType.APPLICATION_JSON));
        scheduleServer.expect(requestTo("http://cam.test/api/v1/subscriptions/by-number/SUB-1038/ramp-schedule"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(scheduleBody, MediaType.APPLICATION_JSON));

        facts.delegate = new HttpAmendmentQuoteFactsSource(
                quotes.build(), schedules.build(), policies(), new ObjectMapper().registerModule(new JavaTimeModule()));

        EvaluateAndSubmitResponse response = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                quoteId, TENANT_A, seller, "3", "USD",
                false, false, null, null, false, null));

        quoteServer.verify();
        scheduleServer.verify();
        return response;
    }

    private void assertStoredRow(Long approvalId, String status, String tier, String breachTypes) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT approval_type, line_id, approval_tier, status, breach_types, tenant_id "
                        + "FROM approval_requests WHERE id = ?",
                approvalId);
        assertThat(row.get("approval_type")).isEqualTo("CONTRACT_MODIFICATION");
        assertThat(row.get("line_id")).isNull();
        assertThat(row.get("approval_tier")).isEqualTo(tier);
        assertThat(row.get("status")).isEqualTo(status);
        assertThat(row.get("breach_types")).isEqualTo(breachTypes);
        assertThat(row.get("tenant_id")).isEqualTo(TENANT_A);
    }

    private String status(Long approvalId) {
        return jdbc.queryForObject("SELECT status FROM approval_requests WHERE id = ?", String.class, approvalId);
    }

    private int rowCount(String quoteId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM approval_requests WHERE quote_id = ?", Integer.class, quoteId);
    }

    /** An amendment quote with no backdating; {@code override} puts a manual price on the only line. */
    private static String quote(String quoteId, String arr, boolean override) {
        String unitPrice = override ? "8" : "10";
        return """
                {
                  "success": true,
                  "data": {
                    "id": %s,
                    "tenantId": "%s",
                    "currency": "USD",
                    "version": 3,
                    "dealType": "AMENDMENT",
                    "arr": "%s",
                    "targetSubscriptionNumber": "SUB-1038",
                    "observedRevision": %d,
                    "startDate": "2026-09-01",
                    "subscriptionEffectiveDate": "2026-08-01",
                    "createdAt": "2026-06-01T00:00:00Z",
                    "lineItems": [
                      {"listPrice": "10", "unitPrice": "%s", "discountRate": "0", "discountAmount": "0"}
                    ]
                  }
                }
                """.formatted(quoteId, TENANT_A, arr, OBSERVED_REVISION, unitPrice);
    }

    private static String schedule(String activeArr, long commercialRevision) {
        return """
                {"success": true, "data": {"activeArr": "%s", "commercialRevision": %d}}
                """.formatted(activeArr, commercialRevision);
    }

    private static CommercialPolicyRepository policies() {
        CommercialPolicy policy = CommercialPolicy.builder().name("finance").status(PolicyStatus.ACTIVE).build();
        policy.addThreshold(PolicyThreshold.builder()
                .thresholdType(ThresholdType.NON_STANDARD_CLAUSE)
                .clauseCode("OQ17_FINANCE_ARR_DELTA")
                .limitValue(FINANCE_THRESHOLD)
                .build());
        CommercialPolicyRepository repository = mock(CommercialPolicyRepository.class);
        when(repository.findByStatusAndDeletedFalse(PolicyStatus.ACTIVE)).thenReturn(List.of(policy));
        return repository;
    }

    /** Lets each step serve its own quote and schedule through a fresh {@link HttpAmendmentQuoteFactsSource}. */
    static final class SwitchableFacts implements AmendmentQuoteFactsSource {
        volatile AmendmentQuoteFactsSource delegate;

        @Override
        public Optional<AmendmentQuoteFacts> find(String quoteId) {
            return delegate == null ? Optional.empty() : delegate.find(quoteId);
        }
    }

    @TestConfiguration
    static class FactsConfig {
        @Bean
        @Primary
        SwitchableFacts switchableAmendmentQuoteFacts() {
            return new SwitchableFacts();
        }
    }
}
