package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.AmendmentRoutingView;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-1037: a service token for tenant B asking the quote-service amendment-approval BFF about a tenant-A quote
 * gets the same 404 as for a quote that does not exist, and approval-routing is never called.
 *
 * <p>{@link AmendmentCrossTenantServiceTokenSecurityTest} proves the HTTP mapping through the RS256 filter chain
 * with a mocked {@link QuoteRepository}. This test runs the real tenant-scoped JPA lookup on PostgreSQL 16, so the
 * 404 comes from the {@code tenant_id} predicate in the database query, not from a stub.</p>
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = AmendmentApprovalCrossTenantIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.default_schema=quote", "spring.flyway.enabled=true",
        "spring.flyway.schemas=quote", "spring.flyway.default-schema=quote",
        "spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.minimum-idle=1",
        "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
})
@DisplayName("DRG-1037: cross-tenant service token gets 404 on amendment approvals (PostgreSQL 16)")
class AmendmentApprovalCrossTenantIntegrationTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final long APPROVAL_ID = 901L;

    private static final ApprovalRoutingClient ROUTING = Mockito.mock(ApprovalRoutingClient.class);

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = "com.opencrm.quote")
    @EnableJpaRepositories(basePackages = "com.opencrm.quote.quote")
    static class App {
        @Bean
        AmendmentApprovalBff amendmentApprovalBff(QuoteRepository quotes) {
            return new AmendmentApprovalBff(quotes, ROUTING, new CurrentActor("service:quote-service-it", false));
        }
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    QuoteRepository quotes;
    @Autowired
    AmendmentApprovalBff bff;

    private long tenantAQuoteId;

    @BeforeEach
    void seed() {
        Mockito.reset(ROUTING);
        tenantAQuoteId = quotes.saveAndFlush(Quote.builder().quoteNumber("Q-AMEND-XT-A").name("Amendment A")
                .tenantId(TENANT_A).customerExternalId("acct-a").status(QuoteStatus.DRAFT)
                .durationInMonths(12).currency("USD").build()).getId();
    }

    @AfterEach
    void cleanUp() {
        TestCallers.clear();
        quotes.deleteAll();
    }

    @Test
    @DisplayName("tenant-B service token: list, approve and reject on a tenant-A quote are 404 and routing is never called")
    void crossTenantServiceTokenIsNotFound() {
        TestCallers.signInServiceInTenant("approval-routing", TENANT_B, "SalesVP");

        assertNotFound(() -> bff.list(tenantAQuoteId), tenantAQuoteId);
        assertNotFound(() -> bff.approve(tenantAQuoteId, APPROVAL_ID, "cross-tenant"), tenantAQuoteId);
        assertNotFound(() -> bff.reject(tenantAQuoteId, APPROVAL_ID, "cross-tenant", null), tenantAQuoteId);

        verifyRoutingNeverCalled();
    }

    @Test
    @DisplayName("a foreign quote and a missing quote give the same 404, so the response does not reveal that the quote exists")
    void foreignQuoteLooksLikeMissingQuote() {
        long missingId = tenantAQuoteId + 10_000L;
        assertThat(quotes.findById(missingId)).isEmpty();

        TestCallers.signInServiceInTenant("approval-routing", TENANT_B, "SalesVP");

        ResourceNotFoundException foreign = catchNotFound(() -> bff.list(tenantAQuoteId));
        ResourceNotFoundException missing = catchNotFound(() -> bff.list(missingId));

        assertThat(foreign.getStatus()).isEqualTo(missing.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreign.getErrorCode()).isEqualTo(missing.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(foreign.getMessage())
                .isEqualTo(new ResourceNotFoundException("Quote", tenantAQuoteId).getMessage());
        assertThat(missing.getMessage())
                .isEqualTo(new ResourceNotFoundException("Quote", missingId).getMessage());

        verifyRoutingNeverCalled();
    }

    @Test
    @DisplayName("control: a tenant-A service token reaches approval-routing for the same quote")
    void sameTenantServiceTokenReachesRouting() {
        String id = String.valueOf(tenantAQuoteId);
        when(ROUTING.listAmendmentApprovals(id)).thenReturn(List.of(AmendmentRoutingView.builder()
                .id(APPROVAL_ID)
                .quoteId(id)
                .approvalType("CONTRACT_MODIFICATION")
                .status("PENDING")
                .approvalTier("SALES_VP")
                .build()));

        TestCallers.signInServiceInTenant("approval-routing", TENANT_A, "CPQ.User");

        assertThat(bff.list(tenantAQuoteId)).extracting(amendmentRoutingView -> amendmentRoutingView.getId()).containsExactly(APPROVAL_ID);
        verify(ROUTING).listAmendmentApprovals(id);
    }

    @Test
    @DisplayName("a service token without tid is refused with 403 TENANT_REQUIRED, not looked up")
    void serviceTokenWithoutTenantIsRefused() {
        TestCallers.signInService("approval-routing", "SalesVP");

        assertThatThrownBy(() -> bff.list(tenantAQuoteId)).isInstanceOfSatisfying(BusinessException.class, refused -> {
            assertThat(refused.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(refused.getErrorCode()).isEqualTo("TENANT_REQUIRED");
        });
        verifyRoutingNeverCalled();
    }

    private static void assertNotFound(ThrowingCallable call, long quoteId) {
        ResourceNotFoundException notFound = catchNotFound(call);
        assertThat(notFound.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(notFound.getMessage()).isEqualTo(new ResourceNotFoundException("Quote", quoteId).getMessage());
    }

    private static ResourceNotFoundException catchNotFound(ThrowingCallable call) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(call);
        assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
        return (ResourceNotFoundException) thrown;
    }

    private static void verifyRoutingNeverCalled() {
        verify(ROUTING, never()).listAmendmentApprovals(any());
        verify(ROUTING, never()).approveAmendment(any(), any(), any());
        verify(ROUTING, never()).rejectAmendment(any(), any(), any(), any());
    }
}
