package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingMatrixSubmitRequest;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.QuotePoolPricing;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.client.RoutingApprovalSubmitRequest;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.RampScheduleGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("submit uses EvaluateQuote and does not write a blocked quote")
class ApprovalPolicyGateTest {

    @Mock
    private ApprovalRequestRepository approvalRepository;
    @Mock
    private QuoteRepository quoteRepository;
    @Mock
    private ApprovalRoutingClient approvalRoutingClient;
    @Mock
    private RampScheduleGuard rampScheduleGuard;
    @Mock
    private QuotePolicyEvaluation quotePolicyEvaluation;

    private ApprovalService approvalService;

    @BeforeEach
    void setUp() {
        approvalService = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository, quoteRepository, approvalRoutingClient, true, rampScheduleGuard, quotePolicyEvaluation);
    }

    @Test
    void blockedVerdictDoesNotWriteAnApproval() {
        Quote quote = draft();
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "BLOCKED", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "MARGIN_FLOOR", "15", "20", "MARGIN_BELOW_FLOOR"))));

        assertThatThrownBy(() -> approvalService.submitForApproval(42L, command()))
                .isInstanceOfSatisfying(PolicyBlockedException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo("POLICY_BLOCKED");
                    assertThat(ex.getReasonCodes()).containsExactly("MARGIN_BELOW_FLOOR");
                    assertThat(ex.getMessage()).contains("15").contains("20");
                });
        verify(approvalRoutingClient, never()).submit(any());
        verify(quoteRepository, never()).save(any());
    }

    @Test
    void requiresApprovalStillSubmitsThroughTheBff() {
        Quote quote = draft();
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "32", "25", null))));
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(pendingAt("CFO"));
        when(approvalRoutingClient.getById(9001L)).thenReturn(pendingAt("CFO"));

        ApprovalRequestDto dto = approvalService.submitForApproval(42L, command());

        verify(approvalRoutingClient).submit(any(RoutingApprovalSubmitRequest.class));
        verify(approvalRepository, never()).save(any());
        assertThat(dto.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
    }

    @Test
    @DisplayName("DRG-960 AC-4: the tier priced on the quote wins over a lower tier in the request")
    void pricedTierReplacesTheRequestedTier() {
        Quote quote = draft();
        quote.setApprovalTier("CFO");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "50", "25", null))));
        RoutingApprovalDto cfo = RoutingApprovalDto.builder().id(9001L).quoteId("42").status("PENDING")
                .approvalTier("CFO").requesterId("seller").submittedAt(Instant.parse("2026-11-24T00:00:00Z")).build();
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(cfo);
        when(approvalRoutingClient.getById(9001L)).thenReturn(cfo);

        approvalService.submitForApproval(42L, command());

        org.mockito.ArgumentCaptor<RoutingApprovalSubmitRequest> sent =
                org.mockito.ArgumentCaptor.forClass(RoutingApprovalSubmitRequest.class);
        verify(approvalRoutingClient).submit(sent.capture());
        assertThat(sent.getValue().getTier()).isEqualTo("CFO");
        assertThat(quote.getApprovalTier()).isEqualTo("CFO");
    }

    @Test
    @DisplayName("DRG-960 AC-4: an identical retry after a priced-tier submit replays instead of conflicting")
    void retryAfterPricedTierSubmitIsIdempotent() {
        Quote quote = draft();
        quote.setApprovalTier("CFO");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "50", "25", null))));
        RoutingApprovalDto cfo = RoutingApprovalDto.builder().id(9001L).quoteId("42").status("PENDING")
                .approvalTier("CFO").requesterId("seller").submittedAt(Instant.parse("2026-11-24T00:00:00Z")).build();
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(cfo);
        when(approvalRoutingClient.getById(9001L)).thenReturn(cfo);

        approvalService.submitForApproval(42L, command());
        ApprovalRequestDto replay = approvalService.submitForApproval(42L, command());

        assertThat(replay.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(replay.getId()).isEqualTo(9001L);
        assertThat(replay.getTier()).isEqualTo(ApprovalTier.CFO);
        verify(approvalRoutingClient, org.mockito.Mockito.times(1)).submit(any(RoutingApprovalSubmitRequest.class));
    }

    @Test
    @DisplayName("DRG-960 AC-4: with a priced tier, a later request for a different tier gets the pending approval back")
    void differentTierWhilePendingReturnsTheExistingApproval() {
        Quote quote = draft();
        quote.setApprovalTier("DEAL_DESK");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "32", "25", null))));
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(pending());
        when(approvalRoutingClient.getById(9001L)).thenReturn(pending());

        approvalService.submitForApproval(42L, command());
        ApprovalRequestDto again = approvalService.submitForApproval(42L,
                ApprovalSubmitRequest.builder().tier(ApprovalTier.CFO).expectedVersion(0L).build());

        assertThat(again.getId()).isEqualTo(9001L);
        assertThat(again.getTier()).isEqualTo(ApprovalTier.DEAL_DESK);
        verify(approvalRoutingClient, org.mockito.Mockito.times(1)).submit(any(RoutingApprovalSubmitRequest.class));
    }

    @Test
    @DisplayName("DRG-983 AC-4: with no priced tier the submit fails closed to the highest tier, whatever the request asks for")
    void unpricedQuoteRoutesToTheHighestTier() {
        Quote quote = draft();
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "32", "25", null))));
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(pendingAt("CFO"));
        when(approvalRoutingClient.getById(9001L)).thenReturn(pendingAt("CFO"));

        approvalService.submitForApproval(42L, command());

        org.mockito.ArgumentCaptor<RoutingApprovalSubmitRequest> sent =
                org.mockito.ArgumentCaptor.forClass(RoutingApprovalSubmitRequest.class);
        verify(approvalRoutingClient).submit(sent.capture());
        assertThat(sent.getValue().getTier()).isEqualTo("CFO");
        assertThat(quote.getApprovalTier()).isEqualTo("CFO");
    }

    @Test
    @DisplayName("DRG-1004: submitting { expectedVersion } with tier=null derives priced SALES_VP tier server-side")
    void submitWithNullTierUsesServerDerivedPricedTier() {
        Quote quote = draft();
        quote.setApprovalTier("SALES_VP");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "32", "25", null))));
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(pendingAt("SALES_VP"));
        when(approvalRoutingClient.getById(9001L)).thenReturn(pendingAt("SALES_VP"));

        ApprovalRequestDto created = approvalService.submitForApproval(
                42L, ApprovalSubmitRequest.builder().expectedVersion(0L).build());

        org.mockito.ArgumentCaptor<RoutingApprovalSubmitRequest> sent =
                org.mockito.ArgumentCaptor.forClass(RoutingApprovalSubmitRequest.class);
        verify(approvalRoutingClient).submit(sent.capture());
        assertThat(sent.getValue().getTier()).isEqualTo("SALES_VP");
        assertThat(created.getTier()).isEqualTo(ApprovalTier.SALES_VP);
    }

    @Test
    @DisplayName("DRG-1004: client-supplied lower tier DEAL_DESK cannot downgrade server-derived SALES_VP tier")
    void clientSuppliedLowerTierCannotDowngradeServerDerivedTier() {
        Quote quote = draft();
        quote.setApprovalTier("SALES_VP");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "REQUIRES_APPROVAL", 0L,
                List.of(new QuotePolicyVerdict.Breach(7L, 1, "DISCOUNT_PERCENT", "32", "25", null))));
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(pendingAt("SALES_VP"));
        when(approvalRoutingClient.getById(9001L)).thenReturn(pendingAt("SALES_VP"));

        approvalService.submitForApproval(
                42L, ApprovalSubmitRequest.builder().tier(ApprovalTier.DEAL_DESK).expectedVersion(0L).build());

        org.mockito.ArgumentCaptor<RoutingApprovalSubmitRequest> sent =
                org.mockito.ArgumentCaptor.forClass(RoutingApprovalSubmitRequest.class);
        verify(approvalRoutingClient).submit(sent.capture());
        assertThat(sent.getValue().getTier()).isEqualTo("SALES_VP");
    }

    @Test
    void singleSubmissionCannotSkipPoolUnionOrInventAReviewerForACleanQuote() {
        var quote = draft();
        quote.setPoolVersion("v1");
        quote.setApprovalTier("CFO");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "PASS", 0L, List.of()));
        var pricing = org.mockito.Mockito.mock(QuotePoolPricing.class);
        org.springframework.test.util.ReflectionTestUtils.setField(approvalService, "poolPricing", pricing);
        var mixed = new RoutingMatrixSubmitRequest.PoolFacts("PENDING", "CFO", List.of("MARGIN_GUIDANCE_BREACH"));
        var clean = new RoutingMatrixSubmitRequest.PoolFacts("APPROVED", null, List.of("NO_CONTRACT"));
        when(pricing.verifySubmission(quote))
                .thenReturn(new QuotePoolPricing.Review(mixed, List.of("DEAL_DESK", "CFO")))
                .thenReturn(new QuotePoolPricing.Review(clean, List.of()));
        assertThatThrownBy(() -> approvalService.submitForApproval(42L, command()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("POOL_MATRIX_REQUIRED"));
        quote.setApprovalTier(null);
        assertThatThrownBy(() -> approvalService.submitForApproval(42L, command()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("APPROVAL_NOT_REQUIRED"));
        verify(approvalRoutingClient, never()).submit(any());
        verify(quoteRepository, never()).save(any());
    }

    @Test
    void poolGuidanceSubmitsAtTheReplayedTierRegardlessOfSellerInput() {
        var quote = draft();
        quote.setPoolVersion("v1");
        quote.setApprovalTier("DEAL_DESK");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quotePolicyEvaluation.evaluate(quote)).thenReturn(new QuotePolicyVerdict(true, "PASS", 0L, List.of()));
        var pricing = org.mockito.Mockito.mock(QuotePoolPricing.class);
        org.springframework.test.util.ReflectionTestUtils.setField(approvalService, "poolPricing", pricing);
        var facts = new RoutingMatrixSubmitRequest.PoolFacts("APPROVED", null, List.of("MARGIN_GUIDANCE_BREACH"));
        when(pricing.verifySubmission(quote)).thenReturn(new QuotePoolPricing.Review(facts, List.of("DEAL_DESK")));
        when(approvalRoutingClient.submit(any())).thenReturn(pending());
        when(approvalRoutingClient.getById(9001L)).thenReturn(pending());
        approvalService.submitForApproval(42L, ApprovalSubmitRequest.builder()
                .tier(ApprovalTier.CFO).expectedVersion(0L).build());
        var sent = org.mockito.ArgumentCaptor.forClass(RoutingApprovalSubmitRequest.class);
        verify(approvalRoutingClient).submit(sent.capture());
        assertThat(sent.getValue().getTier()).isEqualTo("DEAL_DESK");
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
    }

    private static Quote draft() {
        Quote quote = Quote.builder().quoteNumber("Q-100").status(QuoteStatus.DRAFT).build();
        quote.setId(42L);
        quote.setVersion(0L);
        quote.setUuid("quote-uuid");
        return quote;
    }

    private static ApprovalSubmitRequest command() {
        return ApprovalSubmitRequest.builder().tier(ApprovalTier.DEAL_DESK).expectedVersion(0L).build();
    }

    private static RoutingApprovalDto pending() {
        return pendingAt("DEAL_DESK");
    }

    private static RoutingApprovalDto pendingAt(String tier) {
        return RoutingApprovalDto.builder()
                .id(9001L)
                .quoteId("42")
                .status("PENDING")
                .approvalTier(tier)
                .requesterId("seller")
                .submittedAt(Instant.parse("2026-11-24T00:00:00Z"))
                .build();
    }
}
