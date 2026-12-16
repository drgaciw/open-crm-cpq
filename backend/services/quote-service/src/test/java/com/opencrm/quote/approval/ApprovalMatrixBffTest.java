package com.opencrm.quote.approval;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.client.RoutingMatrixSubmitRequest;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuotePoolPricing;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Quote BFF forwards matrix writes and refuses another tenant")
class ApprovalMatrixBffTest {

    @Mock
    private QuoteRepository quotes;
    @Mock
    private ApprovalRoutingClient routing;
    @Mock
    private QuotePolicyEvaluation policyEvaluation;
    @Mock
    private CurrentActor currentActor;
    @Mock
    private QuoteConfigurationPreflight configurationPreflight;
    @InjectMocks
    private ApprovalMatrixBff bff;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"PENDING", "APPROVED"})
    void commercialPassStillForwardsReplayedPoolFactsAndPersistsTheHighestPendingTier(String cfoStatus) {
        Quote quote = Quote.builder().id(7L).tenantId("tenant-a").status(QuoteStatus.DRAFT)
                .poolVersion("v1").approvalTier("CFO").commercialDependencyDigest("digest").build();
        quote.setVersion(4L);
        var pricing = org.mockito.Mockito.mock(QuotePoolPricing.class);
        org.springframework.test.util.ReflectionTestUtils.setField(bff, "poolPricing", pricing);
        var facts = new RoutingMatrixSubmitRequest.PoolFacts("PENDING", "CFO", List.of("MARGIN_GUIDANCE_BREACH"));
        when(pricing.verifySubmission(quote)).thenReturn(new QuotePoolPricing.Review(facts, List.of("DEAL_DESK", "CFO")));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "PASS", 4L, List.of()));
        when(routing.submitMatrix(any())).thenReturn(List.of(
                RoutingApprovalDto.builder().id(5L).quoteId("7").quoteVersion("4").status(cfoStatus).approvalTier("CFO").build(),
                RoutingApprovalDto.builder().id(6L).quoteId("7").quoteVersion("4").status("PENDING").approvalTier("DEAL_DESK").build()));
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder().build());
        }
        var sent = ArgumentCaptor.forClass(RoutingMatrixSubmitRequest.class);
        verify(routing).submitMatrix(sent.capture());
        assertThat(sent.getValue().getPoolFacts()).isEqualTo(facts);
        assertThat(quote.getApprovalTier()).isEqualTo("CFO");
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void pooledRetryCannotRepriceAnOpenMatrixWithANewVersionOrALowerTier() {
        Quote quote = Quote.builder().id(7L).tenantId("tenant-a").status(QuoteStatus.PENDING_APPROVAL)
                .poolVersion("v1").approvalTier("CFO").commercialDependencyDigest("digest").build();
        quote.setVersion(5L);
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            assertThatThrownBy(() -> bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder().build()))
                    .isInstanceOfSatisfying(com.opencrm.common.exception.BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo("APPROVAL_ALREADY_OPEN"));
        }
        verify(routing, never()).submitMatrix(any());
        verify(quotes, never()).save(any());
    }

    @Test
    @DisplayName("submit copies the quote tenant into routing and does not write a local approval")
    void submitForwardsTheQuoteTenant() {
        Quote quote = new Quote();
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setVersion(4L);
        quote.setTenantId("tenant-a");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(requiresApproval());
        when(routing.submitMatrix(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(
                RoutingApprovalDto.builder().id(5L).quoteId("7").status("PENDING").approvalTier("DEAL_DESK").build()));

        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder()
                    .verdict("REQUIRES_APPROVAL")
                    .breaches(List.of(MatrixApprovalSubmitRequest.Breach.builder()
                            .breachType("DISCOUNT_PERCENT")
                            .amount(new BigDecimal("10"))
                            .build()))
                    .build());
        }

        ArgumentCaptor<RoutingMatrixSubmitRequest> sent = ArgumentCaptor.forClass(RoutingMatrixSubmitRequest.class);
        verify(routing).submitMatrix(sent.capture());
        assertThat(sent.getValue().getQuoteTenantId()).isEqualTo("tenant-a");
        assertThat(sent.getValue().getQuoteVersion()).isEqualTo("4");
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.PENDING);
        verify(quotes).save(quote);
    }

    @Test
    @DisplayName("DRG-960 AC-4: the verdict and breaches sent to routing come from the server evaluation, not the body")
    void serverVerdictReplacesTheClientVerdict() {
        Quote quote = new Quote();
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setVersion(4L);
        quote.setTenantId("tenant-a");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(requiresApproval());
        when(routing.submitMatrix(any())).thenReturn(List.of(
                RoutingApprovalDto.builder().id(5L).quoteId("7").status("PENDING").approvalTier("SALES_VP").build()));

        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder()
                    .verdict("PASS")
                    .breaches(List.of(MatrixApprovalSubmitRequest.Breach.builder()
                            .breachType("DISCOUNT_PERCENT").amount(new BigDecimal("1")).build()))
                    .build());
        }

        ArgumentCaptor<RoutingMatrixSubmitRequest> sent = ArgumentCaptor.forClass(RoutingMatrixSubmitRequest.class);
        verify(routing).submitMatrix(sent.capture());
        assertThat(sent.getValue().getVerdict()).isEqualTo("REQUIRES_APPROVAL");
        assertThat(sent.getValue().getBreaches()).singleElement().satisfies(b -> {
            assertThat(b.getBreachType()).isEqualTo("DISCOUNT_PERCENT");
            assertThat(b.getAmount()).isEqualByComparingTo("32");
            assertThat(b.getLimit()).isEqualByComparingTo("25");
        });
    }

    @Test
    @DisplayName("DRG-983 (unchanged): a non-numeric clause actual is sent with amount 0 so it lands in the lowest band")
    void clauseActualUsesAmountZero() {
        Quote quote = new Quote();
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setTenantId("tenant-a");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 4L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "CLAUSE", "NON_STANDARD_PAYMENT_TERMS", null, null))));
        when(routing.submitMatrix(any())).thenReturn(List.of());
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder().build());
        }
        ArgumentCaptor<RoutingMatrixSubmitRequest> sent = ArgumentCaptor.forClass(RoutingMatrixSubmitRequest.class);
        verify(routing).submitMatrix(sent.capture());
        assertThat(sent.getValue().getBreaches()).singleElement().satisfies(b -> {
            assertThat(b.getAmount()).isEqualByComparingTo("0");
            assertThat(b.getClauseCode()).isEqualTo("NON_STANDARD_PAYMENT_TERMS");
        });
    }

    @Test
    @DisplayName("DRG-960 AC-4: a server BLOCKED verdict is refused before routing, whatever the body says")
    void blockedVerdictIsNotRouted() {
        Quote quote = new Quote();
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setTenantId("tenant-a");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "BLOCKED", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "MARGIN_FLOOR", "15", "20", "MARGIN_BELOW_FLOOR"))));
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            assertThatThrownBy(() -> bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder()
                    .verdict("REQUIRES_APPROVAL").build()))
                    .isInstanceOf(PolicyBlockedException.class);
        }
        verify(routing, never()).submitMatrix(any());
    }

    @Test
    @DisplayName("DRG-960 AC-4: no evaluator means no submission (fail closed)")
    void unconfiguredEvaluatorFailsClosed() {
        Quote quote = new Quote();
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setTenantId("tenant-a");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(QuotePolicyVerdict.notConfigured());
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            assertThatThrownBy(() -> bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder().build()))
                    .isInstanceOf(com.opencrm.common.exception.BusinessException.class)
                    .extracting(ex -> ((com.opencrm.common.exception.BusinessException) ex).getErrorCode())
                    .isEqualTo("POLICY_EVALUATOR_UNAVAILABLE");
        }
        verify(routing, never()).submitMatrix(any());
    }

    private static QuotePolicyVerdict requiresApproval() {
        return new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 4L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "32", "25", null)));
    }

    @Test
    @DisplayName("a matrix route replaces an earlier single submission, so its recovery cannot approve the quote")
    void matrixSubmitDetachesTheEarlierSingleSubmission() {
        Quote quote = new Quote();
        quote.setStatus(QuoteStatus.PENDING_APPROVAL);
        quote.setVersion(5L);
        quote.setTenantId("tenant-a");
        quote.setApprovalSubmissionId(3L);
        quote.setApprovalSubmissionVersion(4L);
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(requiresApproval());
        when(routing.submitMatrix(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(
                RoutingApprovalDto.builder().id(5L).quoteId("7").status("PENDING").approvalTier("DEAL_DESK").build()));

        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder().verdict("REQUIRES_APPROVAL").build());
        }

        assertThat(quote.getApprovalSubmissionId()).isNull();
        assertThat(quote.getApprovalSubmissionVersion()).isNull();
    }

    @Test
    @DisplayName("a quote in another tenant is not submitted")
    void otherTenantIsNotSubmitted() {
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-b")).thenReturn(Optional.empty());
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-b");
            assertThatThrownBy(() -> bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder()
                    .verdict("REQUIRES_APPROVAL")
                    .build()))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
        verify(policyEvaluation, never()).evaluate(any());
        verify(routing, never()).submitMatrix(org.mockito.ArgumentMatchers.any());
        verify(quotes, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("DRG-998: submit without a tenant claim is 403 TENANT_REQUIRED (parity with inbox/DRG-993)")
    void submitWithoutTenantIsForbidden() {
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn(null);
            assertThatThrownBy(() -> bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder()
                    .verdict("REQUIRES_APPROVAL")
                    .build()))
                    .isInstanceOfSatisfying(com.opencrm.common.exception.BusinessException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED");
                        assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);
                    });
        }
        verify(quotes, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
        verify(policyEvaluation, never()).evaluate(any());
        verify(routing, never()).submitMatrix(any());
    }

    @Test
    @DisplayName("the inbox without a tenant claim is 403 TENANT_REQUIRED and routing is not called")
    void inboxWithoutTenantIsForbidden() {
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn(null);
            assertThatThrownBy(() -> bff.listPendingApprovals("CFO"))
                    .isInstanceOfSatisfying(com.opencrm.common.exception.BusinessException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED");
                        assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);
                    });
        }
        verify(routing, never()).listInbox(any());
    }

    @Test
    @DisplayName("F-1 the matrix inbox drops CONTRACT_MODIFICATION rows")
    void inboxOmitsAmendmentRows() {
        when(routing.listInbox("DEAL_DESK")).thenReturn(List.of(
                RoutingApprovalDto.builder().id(1L).approvalType("CONTRACT_MODIFICATION").approvalTier("DEAL_DESK").build(),
                RoutingApprovalDto.builder().id(2L).approvalType("QUOTE").approvalTier("DEAL_DESK").build()));
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            assertThat(bff.listPendingApprovals("DEAL_DESK")).extracting(routingApproval -> routingApproval.getId()).containsExactly(2L);
        }
    }

    @Test
    @DisplayName("DRG-1005: inbox preserves server SLA/escalation fields and syncs stale quote.approvalTier")
    void inboxReconcilesEscalatedQuoteTierAndPreservesServerSla() {
        java.time.Instant slaDeadline = java.time.Instant.parse("2026-12-10T18:00:00Z");
        java.time.Instant escalatedAt = java.time.Instant.parse("2026-12-09T18:00:00Z");
        Quote quote = new Quote();
        quote.setId(42L);
        quote.setTenantId("tenant-a");
        quote.setStatus(QuoteStatus.PENDING_APPROVAL);
        quote.setApprovalState(ApprovalState.PENDING);
        quote.setApprovalTier("DEAL_DESK");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, "tenant-a")).thenReturn(Optional.of(quote));
        when(routing.listInbox(null)).thenReturn(List.of(
                RoutingApprovalDto.builder()
                        .id(55L)
                        .quoteId("42")
                        .approvalType("QUOTE")
                        .status("PENDING")
                        .approvalTier("SALES_VP")
                        .slaDeadline(slaDeadline)
                        .escalatedFromTier("DEAL_DESK")
                        .escalatedAt(escalatedAt)
                        .escalationPath("DEAL_DESK->SALES_VP->CFO")
                        .build()));

        List<RoutingApprovalDto> rows;
        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            rows = bff.listPendingApprovals(null);
        }

        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getApprovalTier()).isEqualTo("SALES_VP");
            assertThat(row.getSlaDeadline()).isEqualTo(slaDeadline);
            assertThat(row.getEscalatedFromTier()).isEqualTo("DEAL_DESK");
            assertThat(row.getEscalatedAt()).isEqualTo(escalatedAt);
            assertThat(row.getEscalationPath()).isEqualTo("DEAL_DESK->SALES_VP->CFO");
        });
        assertThat(quote.getApprovalTier()).isEqualTo("SALES_VP");
        verify(quotes).save(quote);
    }

    @Test
    @DisplayName("DRG-1005: client-supplied tier cannot widen inbox access beyond caller's exact role")
    void inboxRefusesUnauthorizedClientSuppliedTier() {
        com.opencrm.security.test.TestCallers.signInUserInTenant("desk-user", "tenant-a", null, "DealDesk");
        try {
            assertThatThrownBy(() -> bff.listPendingApprovals("CFO"))
                    .isInstanceOfSatisfying(com.opencrm.common.exception.BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);
                        assertThat(ex.getErrorCode()).isEqualTo("APPROVER_ROLE_REQUIRED");
                    });
        } finally {
            com.opencrm.security.test.TestCallers.clear();
        }
        verify(routing, never()).listInbox(any());
    }

    @Test
    @DisplayName("DRG-1009: submitForApproval copies quote.customerExternalId as server-derived quoteAccountId")
    void submitForwardsServerDerivedQuoteAccountId() {
        Quote quote = new Quote();
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setVersion(6L);
        quote.setTenantId("tenant-a");
        quote.setCustomerExternalId("acct-enterprise-42");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(requiresApproval());
        when(routing.submitMatrix(any())).thenReturn(List.of(
                RoutingApprovalDto.builder().id(5L).quoteId("7").status("PENDING").approvalTier("DEAL_DESK").build()));

        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder().verdict("REQUIRES_APPROVAL").build());
        }

        ArgumentCaptor<RoutingMatrixSubmitRequest> sent = ArgumentCaptor.forClass(RoutingMatrixSubmitRequest.class);
        verify(routing).submitMatrix(sent.capture());
        assertThat(sent.getValue().getQuoteTenantId()).isEqualTo("tenant-a");
        assertThat(sent.getValue().getQuoteAccountId()).isEqualTo("acct-enterprise-42");
    }

    @Test
    @DisplayName("dev mode without a JWT permits read-only inbox without cross-tenant quote writes while a JWT missing tid is still refused")
    void inboxDevModeWithoutJwtPermitsReadButJwtWithoutTidStillForbidden() {
        ApprovalMatrixBff devBff = new ApprovalMatrixBff(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                quotes, routing, policyEvaluation,
                new com.opencrm.security.CurrentActor("service:quote-service", true));
        java.time.Instant escalatedAt = java.time.Instant.parse("2026-12-09T18:00:00Z");
        when(routing.listInbox(null)).thenReturn(List.of(
                RoutingApprovalDto.builder()
                        .id(11L)
                        .quoteId("42")
                        .approvalType("QUOTE")
                        .approvalTier("SALES_VP")
                        .escalatedFromTier("DEAL_DESK")
                        .escalatedAt(escalatedAt)
                        .build(),
                RoutingApprovalDto.builder().id(12L).quoteId("42").approvalType("CONTRACT_MODIFICATION").approvalTier("DEAL_DESK").build()));

        com.opencrm.security.test.TestCallers.clear();
        assertThat(devBff.listPendingApprovals(null))
                .extracting(routingApproval -> routingApproval.getId())
                .containsExactly(11L);
        verify(quotes, never()).findByIdAndDeletedFalse(any());
        verify(quotes, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
        verify(quotes, never()).save(any());

        com.opencrm.security.test.TestCallers.signInUserInTenant("desk-no-tid", null, null, "DealDesk");
        try {
            assertThatThrownBy(() -> devBff.listPendingApprovals(null))
                    .isInstanceOfSatisfying(com.opencrm.common.exception.BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);
                        assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED");
                    });
        } finally {
            com.opencrm.security.test.TestCallers.clear();
        }
    }
}
