package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.quote.config.GlobalExceptionHandler;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleValidator;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.OpenCrmActorAutoConfiguration;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-989: continuation routes with the real security chain, the real service and the real schedule client, against a
 * stand-in for CAM. A person's preview or authoring call is tenant scoped on CAM's tenant-scoped read, and only the
 * commercial roles may call both routes.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = QuoteContinuationRoutesAccessTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("continuation routes: tenant scope and roles (DRG-989)")
class QuoteContinuationRoutesAccessTest {

    private static final String PREVIEW = "/api/v1/quotes/continuations/preview";
    private static final String AUTHOR = "/api/v1/quotes/continuations";
    private static final String CAM = "http://cam.test";
    private static final String TENANT_READ = CAM + "/api/v1/subscriptions/by-number/SUB-R3/ramp-schedule";
    private static final String INTERNAL_READ = CAM + "/internal/v1/subscriptions/by-number/SUB-R3/ramp-schedule";
    private static final String BODY = "{\"operation\":\"RENEWAL\",\"targetSubscriptionNumber\":\"SUB-R3\","
            + "\"sourceSubscriptionLineUuid\":\"source-line\",\"observedRevision\":7,"
            + "\"customerExternalId\":\"synthetic-customer\",\"currency\":\"USD\",\"quantity\":50}";
    private static final String SCHEDULE = """
            {"success":true,"data":{"subscriptionNumber":"SUB-R3","customerId":"synthetic-customer","currencyCode":"USD",
            "commercialRevision":7,"status":"ACTIVE","startDate":"2027-01-01","endDate":"2029-12-31",
            "lines":[{"acceptedLineUuid":"source-line","productExternalId":"synthetic-product","lineItemType":"SAAS_SEAT_NAMED",
            "productType":"SAAS_SEAT_NAMED","billingFrequency":"ANNUAL","billingAnchorDate":"2027-01-01","provenance":"ACCEPTED_PRICED",
            "periods":[{"sequence":1,"startMonth":1,"months":36,"quantity":50,"netUnitPrice":40,"netMonthly":2000,"periodAmount":72000,
            "startDate":"2027-01-01","endDate":"2029-12-31","contractedEndDate":"2029-12-31","applied":true,"retired":false}]}]}}
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({OpenCrmSecurityAutoConfiguration.class, OpenCrmActorAutoConfiguration.class})
    @Import({TestJwtDecoderConfiguration.class, QuoteContinuationController.class, GlobalExceptionHandler.class,
            SubscriptionScheduleClient.class, com.opencrm.quote.security.QuoteLineBulkRemoveAuthorization.class})
    static class App {
        @Bean
        RestClient.Builder subscriptionScheduleBuilder() {
            return RestClient.builder().baseUrl(CAM);
        }

        @Bean
        MockRestServiceServer internalServer(@Qualifier("subscriptionScheduleBuilder") RestClient.Builder builder) {
            return MockRestServiceServer.bindTo(builder).build();
        }

        @Bean("subscriptionScheduleRestClient")
        RestClient subscriptionScheduleRestClient(
                @Qualifier("subscriptionScheduleBuilder") RestClient.Builder builder, MockRestServiceServer internalServer) {
            return builder.build();
        }

        @Bean
        RestClient.Builder subscriptionOwnershipBuilder() {
            return RestClient.builder().baseUrl(CAM);
        }

        @Bean
        MockRestServiceServer tenantServer(@Qualifier("subscriptionOwnershipBuilder") RestClient.Builder builder) {
            return MockRestServiceServer.bindTo(builder).build();
        }

        @Bean("subscriptionOwnershipRestClient")
        RestClient subscriptionOwnershipRestClient(
                @Qualifier("subscriptionOwnershipBuilder") RestClient.Builder builder, MockRestServiceServer tenantServer) {
            return builder.build();
        }

        @Bean
        QuoteContinuationService continuationService(SubscriptionScheduleClient schedules) {
            RampPricingProperties properties = new RampPricingProperties();
            properties.setEnabled(true);
            return new QuoteContinuationService(schedules, Mockito.mock(QuoteRepository.class),
                    Mockito.mock(QuoteLineItemRepository.class), Mockito.mock(QuoteNumberGenerator.class),
                    Mappers.getMapper(QuoteMapper.class), properties,
                    new RampScheduleAttacher(properties, new RampScheduleValidator(), new RampEscalatorExpander()),
                    new ObjectMapper().findAndRegisterModules(), Mockito.mock(JdbcTemplate.class),
                    new CurrentActor("service:quote-service", false), Mockito.mock(RestClient.class));
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired QuoteContinuationService continuations;
    @Autowired @Qualifier("internalServer") MockRestServiceServer internal;
    @Autowired @Qualifier("tenantServer") MockRestServiceServer tenantRead;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        internal.reset();
        tenantRead.reset();
        internalReads.set(0);
        tenantReads.set(0);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private final AtomicInteger internalReads = new AtomicInteger();
    private final AtomicInteger tenantReads = new AtomicInteger();

    /** CAM stand-in that answers with the schedule and counts the call, so "never read" fails as an assertion. */
    private void countInternalReads() {
        internal.expect(manyTimes(), requestTo(INTERNAL_READ)).andRespond(request -> {
            internalReads.incrementAndGet();
            return withSuccess(SCHEDULE, MediaType.APPLICATION_JSON).createResponse(request);
        });
    }

    private void countTenantReads() {
        tenantRead.expect(manyTimes(), requestTo(TENANT_READ)).andRespond(request -> {
            tenantReads.incrementAndGet();
            return withSuccess(SCHEDULE, MediaType.APPLICATION_JSON).createResponse(request);
        });
    }

    private static String seller(String tenant) {
        return TestTokens.user("seller", "CPQ.User").tenantId(tenant).bearer();
    }

    private org.springframework.test.web.servlet.ResultActions call(String path, String bearer) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(BODY);
        return mvc.perform(bearer == null ? request : request.header(HttpHeaders.AUTHORIZATION, bearer));
    }

    // ----- tenant scope -----

    @Test
    @DisplayName("preview of a subscription the caller's tenant does not own is 404 and no schedule is read")
    void previewOfAnotherTenantsSubscriptionIsNotFound() throws Exception {
        tenantRead.expect(requestTo(TENANT_READ)).andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        countInternalReads();

        var response = call(PREVIEW, seller("tenant-b")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data").doesNotExist()).andReturn().getResponse().getContentAsString();

        assertThat(response).doesNotContain("synthetic-product").doesNotContain("synthetic-customer");
        assertThat(internalReads).hasValue(0);
        tenantRead.verify();
    }

    @Test
    @DisplayName("a subscription that does not exist answers exactly as another tenant's does")
    void missingSubscriptionLooksTheSameAsAnotherTenants() throws Exception {
        tenantRead.expect(requestTo(TENANT_READ)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        String foreign = call(PREVIEW, seller("tenant-b")).andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        tenantRead.reset();
        tenantRead.expect(requestTo(TENANT_READ)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        String missing = call(PREVIEW, seller("tenant-c")).andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        // Only the envelope timestamp may differ.
        assertThat(missing.replaceAll("\"timestamp\":\"[^\"]*\"", "")).isEqualTo(foreign.replaceAll("\"timestamp\":\"[^\"]*\"", ""));
    }

    @Test
    @DisplayName("authoring against another tenant's subscription is 404 as well")
    void authoringAgainstAnotherTenantsSubscriptionIsNotFound() throws Exception {
        tenantRead.expect(requestTo(TENANT_READ)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        countInternalReads();

        call(AUTHOR, seller("tenant-b")).andExpect(status().isNotFound());

        assertThat(internalReads).hasValue(0);
    }

    @Test
    @DisplayName("the owning tenant still previews its own subscription")
    void owningTenantStillPreviews() throws Exception {
        tenantRead.expect(requestTo(TENANT_READ)).andRespond(withSuccess(SCHEDULE, MediaType.APPLICATION_JSON));
        internal.expect(requestTo(INTERNAL_READ)).andRespond(withSuccess(SCHEDULE, MediaType.APPLICATION_JSON));

        call(PREVIEW, seller("tenant-a")).andExpect(status().isOk()).andExpect(jsonPath("$.data").exists());

        tenantRead.verify();
        internal.verify();
    }

    // ----- roles -----

    @Test
    @DisplayName("no token is 401 on both routes and CAM is never read")
    void noTokenIsUnauthorized() throws Exception {
        countInternalReads();
        for (String path : new String[] {PREVIEW, AUTHOR}) {
            call(path, null).andExpect(status().isUnauthorized());
        }
        assertThat(internalReads).hasValue(0);
    }

    @Test
    @DisplayName("a token with no role, and Admin, are 403 on both routes and CAM is never read")
    void callersWithoutACommercialRoleAreForbidden() throws Exception {
        countInternalReads();
        countTenantReads();
        for (String path : new String[] {PREVIEW, AUTHOR}) {
            call(path, TestTokens.user("nobody").tenantId("tenant-a").bearer()).andExpect(status().isForbidden());
            call(path, TestTokens.user("admin", "Admin").tenantId("tenant-a").bearer()).andExpect(status().isForbidden());
        }
        assertThat(internalReads).hasValue(0);
        assertThat(tenantReads).hasValue(0);
    }

    @ParameterizedTest(name = "preview passes the role gate for {0}")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO"})
    void previewPassesTheGateForEachCommercialRole(String role) throws Exception {
        tenantRead.expect(requestTo(TENANT_READ)).andRespond(withSuccess(SCHEDULE, MediaType.APPLICATION_JSON));
        internal.expect(requestTo(INTERNAL_READ)).andRespond(withSuccess(SCHEDULE, MediaType.APPLICATION_JSON));

        call(PREVIEW, TestTokens.user("u-" + role, role).tenantId("tenant-a").bearer()).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "authoring passes the role gate for {0}")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO"})
    void authoringPassesTheGateForEachCommercialRole(String role) throws Exception {
        tenantRead.expect(requestTo(TENANT_READ)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        countInternalReads();

        // The gate lets the role through; the unowned subscription then ends the call at 404, never 401 or 403.
        call(AUTHOR, TestTokens.user("u-" + role, role).tenantId("tenant-a").bearer()).andExpect(status().isNotFound());
    }

    // ----- stored quotes: validation reads the subscription that was checked when the quote was authored -----

    @Test
    @DisplayName("validating a stored continuation quote for a caller without a commercial role uses the internal read only")
    void validatingAStoredQuoteDoesNotUseTheCallerGuard() throws Exception {
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL).targetSubscriptionNumber("SUB-R3")
                .sourceSubscriptionLineUuid("source-line").observedRevision(7L)
                .customerExternalId("synthetic-customer").currency("USD").quantity(50).build();
        Quote stored = Quote.builder().quoteNumber("Q-1").name("n").customerExternalId("synthetic-customer")
                .currency("USD").dealType(DealType.RENEWAL)
                .continuationOperation(QuoteContinuationRequest.Operation.RENEWAL)
                .targetSubscriptionNumber("SUB-R3").observedRevision(7L)
                .continuationRequestJson(new ObjectMapper().findAndRegisterModules().writeValueAsString(request)).build();
        // CAM would refuse this caller on the tenant-scoped read (no commercial role).
        tenantRead.expect(manyTimes(), requestTo(TENANT_READ)).andRespond(request1 -> {
            tenantReads.incrementAndGet();
            return withStatus(HttpStatus.FORBIDDEN).createResponse(request1);
        });
        countInternalReads();
        var buyer = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none").subject("buyer")
                .claim("tid", "tenant-a").claim("oid", "buyer-1").claim("scp", "access_as_user").claim("azp", "deal-room").build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(
                        buyer, org.springframework.security.core.authority.AuthorityUtils.NO_AUTHORITIES));
        try {
            try {
                continuations.validate(stored, java.util.List.of());
            } catch (com.opencrm.common.exception.BusinessException expectedLaterCheck) {
                assertThat(expectedLaterCheck.getErrorCode()).isNotEqualTo("SUBSCRIPTION_SCHEDULE_UNAVAILABLE");
            }
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }

        assertThat(tenantReads).hasValue(0);
        assertThat(internalReads).hasValue(1);
    }
}
