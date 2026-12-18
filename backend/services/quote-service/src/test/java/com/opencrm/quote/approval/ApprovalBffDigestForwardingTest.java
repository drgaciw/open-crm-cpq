package com.opencrm.quote.approval;

import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.client.RoutingApprovalSubmitRequest;
import com.opencrm.quote.client.RoutingMatrixSubmitRequest;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.CommercialDependencyDigest;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
import com.opencrm.quote.ramp.RampScheduleGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-1025 (Quote BFF Half): proves ApprovalMatrixBff and ApprovalService forward server-derived
 * calculationDigest (commercialDependencyDigest), policyVersion, and quoteVersion to approval-routing
 * and never trust client-supplied verdict or tier.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-1025 Quote BFF: server-derived calculationDigest, policyVersion, and quoteVersion forwarding")
class ApprovalBffDigestForwardingTest {

    @Mock
    private QuoteRepository quoteRepository;
    @Mock
    private ApprovalRoutingClient approvalRoutingClient;
    @Mock
    private QuotePolicyEvaluation policyEvaluation;
    @Mock
    private ApprovalRequestRepository approvalRequestRepository;
    @Mock
    private RampScheduleGuard rampScheduleGuard;

    @Test
    @DisplayName("ApprovalMatrixBff forwards stored commercialDependencyDigest, server policyVersion, and quoteVersion")
    void matrixBffForwardsServerDerivedDigestPolicyVersionAndQuoteVersion() {
        ApprovalMatrixBff bff = new ApprovalMatrixBff(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                quoteRepository, approvalRoutingClient, policyEvaluation);
        Quote quote = Quote.builder()
                .quoteNumber("Q-1025-M")
                .customerExternalId("acct-42")
                .tenantId("tenant-1")
                .status(QuoteStatus.DRAFT)
                .currency("USD")
                .commercialDependencyDigest("d".repeat(64))
                .build();
        quote.setId(7L);
        quote.setVersion(9L);

        when(quoteRepository.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-1")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(
                true,
                "REQUIRES_APPROVAL",
                9L,
                List.of(new QuotePolicyVerdict.Breach(11L, 3, "DISCOUNT_PERCENT", "32", "25", "DISCOUNT_EXCEEDED")),
                false,
                5));
        when(approvalRoutingClient.submitMatrix(any())).thenReturn(List.of(
                RoutingApprovalDto.builder().id(50L).quoteId("7").status("PENDING").approvalTier("SALES_VP").build()));

        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-1");
            bff.submitForApproval(7L, MatrixApprovalSubmitRequest.builder()
                    .verdict("PASS") // ignored: server verdict wins
                    .build());
        }

        ArgumentCaptor<RoutingMatrixSubmitRequest> captor = ArgumentCaptor.forClass(RoutingMatrixSubmitRequest.class);
        verify(approvalRoutingClient).submitMatrix(captor.capture());
        RoutingMatrixSubmitRequest sent = captor.getValue();
        assertThat(sent.getQuoteVersion()).isEqualTo("9");
        assertThat(sent.getCalculationDigest()).isEqualTo("d".repeat(64));
        assertThat(sent.getPolicyVersion()).isEqualTo(5);
        assertThat(sent.getVerdict()).isEqualTo("REQUIRES_APPROVAL");
        assertThat(sent.getQuoteAccountId()).isEqualTo("acct-42");
    }

    @Test
    @DisplayName("ApprovalMatrixBff computes server digest when quote has none stored and derives policyVersion from breaches")
    void matrixBffComputesFallbackDigestAndDerivesBreachPolicyVersion() {
        ApprovalMatrixBff bff = new ApprovalMatrixBff(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                quoteRepository, approvalRoutingClient, policyEvaluation);
        Quote quote = Quote.builder()
                .quoteNumber("Q-1025-M2")
                .customerExternalId("acct-42")
                .tenantId("tenant-1")
                .status(QuoteStatus.DRAFT)
                .currency("USD")
                .build();
        quote.setId(8L);
        quote.setVersion(2L);
        QuoteLineItem line = QuoteLineItem.builder()
                .quote(quote)
                .productExternalId("SKU-1")
                .quantity(5)
                .listPrice(new BigDecimal("100.00"))
                .unitPrice(new BigDecimal("80.00"))
                .extendedAmount(new BigDecimal("400.00"))
                .build();
        quote.getLineItems().add(line);
        String expectedDigest = CommercialDependencyDigest.compute(quote, quote.getLineItems());

        when(quoteRepository.findByIdAndTenantIdAndDeletedFalse(8L, "tenant-1")).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(
                true,
                "REQUIRES_APPROVAL",
                2L,
                List.of(
                        new QuotePolicyVerdict.Breach(11L, 2, "DISCOUNT_PERCENT", "32", "25", null),
                        new QuotePolicyVerdict.Breach(12L, 4, "MARGIN_FLOOR", "19", "22", null))));
        when(approvalRoutingClient.submitMatrix(any())).thenReturn(List.of());

        try (MockedStatic<QuoteTenantResolver> tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-1");
            bff.submitForApproval(8L, MatrixApprovalSubmitRequest.builder().build());
        }

        ArgumentCaptor<RoutingMatrixSubmitRequest> captor = ArgumentCaptor.forClass(RoutingMatrixSubmitRequest.class);
        verify(approvalRoutingClient).submitMatrix(captor.capture());
        assertThat(captor.getValue().getCalculationDigest()).isEqualTo(expectedDigest);
        assertThat(captor.getValue().getPolicyVersion()).isEqualTo(4);
        assertThat(captor.getValue().getQuoteVersion()).isEqualTo("2");
    }

    @Test
    @DisplayName("ApprovalService forwards server-derived calculationDigest, policyVersion, and quoteVersion while ignoring client tier")
    void approvalServiceForwardsServerDigestPolicyVersionAndQuoteVersion() {
        ApprovalService approvalService = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRequestRepository,
                quoteRepository,
                approvalRoutingClient,
                false,
                rampScheduleGuard,
                policyEvaluation);
        Quote quote = Quote.builder()
                .quoteNumber("Q-1025-S")
                .customerExternalId("acct-99")
                .tenantId("tenant-1")
                .status(QuoteStatus.DRAFT)
                .currency("USD")
                .approvalState(ApprovalState.NONE)
                .approvalTier("SALES_VP")
                .commercialDependencyDigest("e".repeat(64))
                .build();
        quote.setId(15L);
        quote.setUuid("uuid-15");
        quote.setVersion(6L);

        when(quoteRepository.findByIdAndDeletedFalse(15L)).thenReturn(Optional.of(quote));
        when(policyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(
                true,
                "REQUIRES_APPROVAL",
                6L,
                List.of(new QuotePolicyVerdict.Breach(21L, 7, "DISCOUNT_PERCENT", "35", "20", null))));
        RoutingApprovalDto remote = RoutingApprovalDto.builder()
                .id(100L)
                .quoteId("15")
                .approvalTier("SALES_VP")
                .status("PENDING")
                .build();
        when(approvalRoutingClient.submit(any())).thenReturn(remote);
        when(approvalRoutingClient.getById(100L)).thenReturn(remote);
        when(quoteRepository.save(quote)).thenReturn(quote);

        approvalService.submitForApproval(15L, ApprovalSubmitRequest.builder()
                .expectedVersion(6L)
                .tier(ApprovalTier.DEAL_DESK) // ignored: server priced tier SALES_VP wins
                .build());

        ArgumentCaptor<RoutingApprovalSubmitRequest> captor = ArgumentCaptor.forClass(RoutingApprovalSubmitRequest.class);
        verify(approvalRoutingClient).submit(captor.capture());
        RoutingApprovalSubmitRequest sent = captor.getValue();
        assertThat(sent.getTier()).isEqualTo("SALES_VP");
        assertThat(sent.getQuoteVersion()).isEqualTo("6");
        assertThat(sent.getCalculationDigest()).isEqualTo("e".repeat(64));
        assertThat(sent.getPolicyVersion()).isEqualTo(7);
    }
}
