package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-1010: canonical-tier margin-exception (DISCOUNT) rows appear in the deal-desk pending inbox
 * and can be decided cleanly while never releasing or mutating the quote's status by themselves.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-1010: margin-exception DISCOUNT rows in deal-desk inbox do not release the quote")
class DiscountExceptionQueueIsolationTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String ACCOUNT_A = "acct-a";

    @Mock
    private ApprovalRequestRepository approvalRepository;
    @Mock
    private QuoteRepository quoteRepository;
    @Mock
    private ApprovalRoutingClient approvalRoutingClient;
    @Mock
    private RampScheduleGuard rampScheduleGuard;

    private ApprovalService approvalService;

    @BeforeEach
    void setUp() {
        approvalService = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository, quoteRepository, approvalRoutingClient, true, rampScheduleGuard);
    }

    @AfterEach
    void clearCaller() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("canonical-tier DISCOUNT rows (DEAL_DESK, SALES_VP, CFO) appear in getPendingApprovals and do not hide legacy quote rows")
    void canonicalDiscountRowsAppearInUnscopedPendingInboxWithoutCollidingWithLegacyQuoteRows() {
        Instant sla = Instant.parse("2026-12-10T12:00:00Z");
        when(approvalRoutingClient.getPending()).thenReturn(List.of(
                discountRow(101L, "42", "DEAL_DESK", "line-1", sla),
                discountRow(102L, "43", "SALES_VP", "line-2", sla),
                discountRow(103L, "44", "CFO", "line-3", sla),
                RoutingApprovalDto.builder()
                        .id(104L).quoteId("45").approvalType("DISCOUNT").approvalTier("MANAGER")
                        .status("PENDING").build()));

        ApprovalRequest legacyQuoteRow = ApprovalRequest.builder()
                .quoteId(42L)
                .tier(ApprovalTier.DEAL_DESK)
                .status(ApprovalStatus.PENDING)
                .requestedBy("legacy-seller")
                .build();
        legacyQuoteRow.setId(500L);
        when(approvalRepository.findByStatusAndDeletedFalse(ApprovalStatus.PENDING))
                .thenReturn(List.of(legacyQuoteRow));

        List<ApprovalRequestDto> pending = approvalService.getPendingApprovals();

        assertThat(pending).extracting(request -> request.getId()).containsExactly(101L, 102L, 103L, 500L);
        assertThat(pending).extracting(request -> request.getTier())
                .containsExactly(ApprovalTier.DEAL_DESK, ApprovalTier.SALES_VP, ApprovalTier.CFO, ApprovalTier.DEAL_DESK);
        assertThat(pending.getFirst().getSlaDeadline()).isEqualTo(sla);
    }

    @Test
    @DisplayName("canonical-tier DISCOUNT rows appear in tenant/account-scoped pendingForScope while hiding foreign quotes")
    void canonicalDiscountRowsAppearInScopedPendingInbox() {
        TestCallers.signInUserInTenant("desk-1", TENANT_A, ACCOUNT_A, "DealDesk");
        Instant sla = Instant.parse("2026-12-10T12:00:00Z");

        Quote ownQuote = quote(42L, QuoteStatus.IN_REVIEW, ApprovalState.NONE, TENANT_A, ACCOUNT_A);
        when(approvalRoutingClient.getPending()).thenReturn(List.of(
                discountRow(101L, "42", "DEAL_DESK", "line-1", sla),
                discountRow(102L, "99", "SALES_VP", "line-9", sla)));
        when(quoteRepository.findByIdInAndTenantIdAndDeletedFalse(List.of(42L, 99L), TENANT_A))
                .thenReturn(List.of(ownQuote));
        when(approvalRepository.findByStatusForTenant(ApprovalStatus.PENDING, TENANT_A, ACCOUNT_A))
                .thenReturn(List.of());

        List<ApprovalRequestDto> pending = approvalService.getPendingApprovals();

        assertThat(pending).extracting(request -> request.getId()).containsExactly(101L);
        assertThat(pending.getFirst().getQuoteId()).isEqualTo(42L);
        assertThat(pending.getFirst().getTier()).isEqualTo(ApprovalTier.DEAL_DESK);
        assertThat(pending.getFirst().getSlaDeadline()).isEqualTo(sla);
    }

    @ParameterizedTest(name = "approving line-level DISCOUNT row while quote is {0} records decision without releasing quote")
    @EnumSource(value = QuoteStatus.class, names = {"DRAFT", "IN_REVIEW", "PENDING_APPROVAL"})
    void approvingLineDiscountRowNeverReleasesQuote(QuoteStatus initialStatus) {
        ApprovalState initialApprovalState = initialStatus == QuoteStatus.PENDING_APPROVAL
                ? ApprovalState.PENDING
                : ApprovalState.NONE;
        Quote quote = quote(42L, initialStatus, initialApprovalState, TENANT_A, ACCOUNT_A);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));

        RoutingApprovalDto pending = discountRow(201L, "42", "DEAL_DESK", "line-7",
                Instant.parse("2026-12-10T12:00:00Z"));
        RoutingApprovalDto approved = RoutingApprovalDto.builder()
                .id(201L)
                .quoteId("42")
                .accountId(ACCOUNT_A)
                .lineId("line-7")
                .approvalType("DISCOUNT")
                .status("APPROVED")
                .approvalTier("DEAL_DESK")
                .approverId("desk-1")
                .approvedAt(Instant.parse("2026-12-09T13:00:00Z"))
                .decisionComment("margin exception ok")
                .build();
        when(approvalRoutingClient.getById(201L)).thenReturn(pending);
        when(approvalRoutingClient.approve(201L, "margin exception ok", 3L)).thenReturn(approved);

        ApprovalRequestDto result = approvalService.approveRequest(
                201L, ApprovalResponseRequest.builder().comments("margin exception ok").build());

        assertThat(result.getId()).isEqualTo(201L);
        assertThat(result.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(result.getApprover()).isEqualTo("desk-1");
        assertThat(quote.getStatus()).isEqualTo(initialStatus);
        assertThat(quote.getApprovalState()).isEqualTo(initialApprovalState);
        verify(approvalRoutingClient).approve(201L, "margin exception ok", 3L);
        verify(approvalRoutingClient, never()).getByQuoteId(any());
        verify(quoteRepository, never()).save(any());
    }

    @ParameterizedTest(name = "rejecting line-level DISCOUNT row while quote is {0} records rejection cleanly without mutating quote")
    @EnumSource(value = QuoteStatus.class, names = {"DRAFT", "IN_REVIEW", "PENDING_APPROVAL"})
    void rejectingLineDiscountRowRecordsRejectionWithoutMutatingQuote(QuoteStatus initialStatus) {
        ApprovalState initialApprovalState = initialStatus == QuoteStatus.PENDING_APPROVAL
                ? ApprovalState.PENDING
                : ApprovalState.NONE;
        Quote quote = quote(42L, initialStatus, initialApprovalState, TENANT_A, ACCOUNT_A);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));

        RoutingApprovalDto pending = discountRow(202L, "42", "SALES_VP", "line-8",
                Instant.parse("2026-12-10T12:00:00Z"));
        RoutingApprovalDto rejected = RoutingApprovalDto.builder()
                .id(202L)
                .quoteId("42")
                .accountId(ACCOUNT_A)
                .lineId("line-8")
                .approvalType("DISCOUNT")
                .status("REJECTED")
                .approvalTier("SALES_VP")
                .approverId("vp-1")
                .rejectedAt(Instant.parse("2026-12-09T13:05:00Z"))
                .decisionComment("margin too low")
                .build();
        when(approvalRoutingClient.getById(202L)).thenReturn(pending);
        when(approvalRoutingClient.reject(202L, "margin too low", 3L)).thenReturn(rejected);

        ApprovalRequestDto result = approvalService.rejectRequest(
                202L, ApprovalResponseRequest.builder().comments("margin too low").build());

        assertThat(result.getId()).isEqualTo(202L);
        assertThat(result.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(quote.getStatus()).isEqualTo(initialStatus);
        assertThat(quote.getApprovalState()).isEqualTo(initialApprovalState);
        verify(approvalRoutingClient).reject(202L, "margin too low", 3L);
        verify(quoteRepository, never()).save(any());
    }

    @Test
    @DisplayName("line-level DISCOUNT row cannot be decided on a terminal or missing quote")
    void lineDiscountRowRefusedOnTerminalOrMissingQuote() {
        Quote approvedQuote = quote(42L, QuoteStatus.APPROVED, ApprovalState.APPROVED, TENANT_A, ACCOUNT_A);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(approvedQuote));
        when(approvalRoutingClient.getById(203L)).thenReturn(
                discountRow(203L, "42", "DEAL_DESK", "line-1", Instant.parse("2026-12-10T12:00:00Z")));

        assertThatThrownBy(() -> approvalService.approveRequest(203L, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("QUOTE_NOT_PENDING_APPROVAL");
                });

        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> approvalService.approveRequest(203L, null))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(approvalRoutingClient, never()).approve(any(), any());
        verify(approvalRoutingClient, never()).approve(any(), any(), any());
    }

    @Test
    @DisplayName("standard quote-level PRICING_OVERRIDE approval still releases the quote when no open siblings remain")
    void standardQuoteLevelApprovalStillReleasesQuote() {
        Quote quote = quote(42L, QuoteStatus.PENDING_APPROVAL, ApprovalState.PENDING, TENANT_A, ACCOUNT_A);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);

        RoutingApprovalDto pending = RoutingApprovalDto.builder()
                .id(301L)
                .quoteId("42")
                .approvalType("PRICING_OVERRIDE")
                .status("PENDING")
                .approvalTier("SALES_VP")
                .build();
        RoutingApprovalDto approved = RoutingApprovalDto.builder()
                .id(301L)
                .quoteId("42")
                .approvalType("PRICING_OVERRIDE")
                .status("APPROVED")
                .approvalTier("SALES_VP")
                .approverId("vp-1")
                .approvedAt(Instant.parse("2026-12-09T14:00:00Z"))
                .build();
        when(approvalRoutingClient.getById(301L)).thenReturn(pending);
        when(approvalRoutingClient.approve(301L, "approved", 3L)).thenReturn(approved);
        when(approvalRoutingClient.getByQuoteId(42L)).thenReturn(List.of(approved));

        ApprovalRequestDto result = approvalService.approveRequest(
                301L, ApprovalResponseRequest.builder().comments("approved").build());

        assertThat(result.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
        verify(quoteRepository).save(quote);
    }

    private static Quote quote(Long id, QuoteStatus status, ApprovalState approvalState, String tenant, String account) {
        Quote q = Quote.builder()
                .quoteNumber("Q-" + id)
                .status(status)
                .approvalState(approvalState)
                .tenantId(tenant)
                .customerExternalId(account)
                .build();
        q.setId(id);
        q.setVersion(3L);
        return q;
    }

    private static RoutingApprovalDto discountRow(Long id, String quoteId, String tier, String lineId, Instant sla) {
        return RoutingApprovalDto.builder()
                .id(id)
                .quoteId(quoteId)
                .accountId(ACCOUNT_A)
                .lineId(lineId)
                .approvalType("DISCOUNT")
                .status("PENDING")
                .approvalTier(tier)
                .requestedDiscount(new BigDecimal("25.00"))
                .slaDeadline(sla)
                .submittedAt(Instant.parse("2026-12-09T12:00:00Z"))
                .build();
    }
}
