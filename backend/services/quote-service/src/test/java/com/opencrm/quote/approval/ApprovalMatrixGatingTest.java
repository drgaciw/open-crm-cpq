package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.ApprovalState;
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

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DRG-286: a quote is not APPROVED while an approval on it is open, and a stale sibling cannot revive it. */
@ExtendWith(MockitoExtension.class)
@DisplayName("Quote projection of a multi-row approval route")
class ApprovalMatrixGatingTest {

    @Mock
    private ApprovalRequestRepository approvalRepository;
    @Mock
    private QuoteRepository quotes;
    @Mock
    private ApprovalRoutingClient routing;

    private ApprovalService service;

    @BeforeEach
    void setUp() {
        service = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository, quotes, routing, true, mock(RampScheduleGuard.class));
    }

    @Test
    @DisplayName("approving one row keeps the quote pending while a sibling row is pending")
    void oneApprovalDoesNotApproveTheQuoteWhileASiblingIsPending() {
        Quote quote = quote(QuoteStatus.PENDING_APPROVAL, ApprovalState.PENDING);
        when(routing.getById(1L)).thenReturn(row(1L, "PENDING"));
        when(routing.approve(1L, null)).thenReturn(row(1L, "APPROVED"));
        lenient().when(routing.getByQuoteId(42L)).thenReturn(List.of(row(1L, "APPROVED"), row(2L, "PENDING")));

        service.approveRequest(1L, null);

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    @DisplayName("approving the last open row approves the quote")
    void theLastApprovalApprovesTheQuote() {
        Quote quote = quote(QuoteStatus.PENDING_APPROVAL, ApprovalState.PENDING);
        when(routing.getById(2L)).thenReturn(row(2L, "PENDING"));
        when(routing.approve(2L, null)).thenReturn(row(2L, "APPROVED"));
        lenient().when(routing.getByQuoteId(42L)).thenReturn(List.of(
                row(1L, "APPROVED"), row(2L, "APPROVED"), row(3L, "CANCELLED"), row(4L, "REJECTED")));

        service.approveRequest(2L, null);

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    @DisplayName("a sibling of a rejected row cannot be approved, rejected or escalated on the Draft quote")
    void aSiblingCannotBeDecidedAfterTheQuoteReturnedToDraft() {
        Quote quote = quote(QuoteStatus.DRAFT, ApprovalState.REJECTED);
        when(routing.getById(2L)).thenReturn(row(2L, "PENDING"));
        lenient().when(routing.approve(2L, null)).thenReturn(row(2L, "APPROVED"));
        lenient().when(routing.reject(2L, null)).thenReturn(row(2L, "REJECTED"));
        lenient().when(routing.escalate(2L)).thenReturn(row(2L, "PENDING"));

        assertNotPending(() -> service.approveRequest(2L, null));
        assertNotPending(() -> service.rejectRequest(2L, null));
        assertNotPending(() -> service.escalateRequest(2L));

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.REJECTED);
        verify(routing, never()).approve(anyLong(), nullable(String.class));
        verify(routing, never()).reject(any(), any());
        verify(routing, never()).escalate(any());
        verify(quotes, never()).save(any());
    }

    @Test
    @DisplayName("rows cancelled by a rejection are not shown as quote approvals")
    void cancelledRowsAreNotShownInQuoteApprovals() {
        when(routing.getByQuoteId(42L)).thenReturn(List.of(row(1L, "REJECTED"), row(2L, "CANCELLED")));

        assertThat(service.getByQuoteId(42L)).extracting(request -> request.getId()).containsExactly(1L);
    }

    @Test
    @DisplayName("DRG-1003: 2-step sequential matrix route holds PENDING_APPROVAL after step 1 and approves quote after final step 2")
    void twoStepMatrixRouteHoldsUntilFinalStepApproved() {
        Quote quote = quote(QuoteStatus.PENDING_APPROVAL, ApprovalState.PENDING);
        RoutingApprovalDto step1Pending = matrixRow(10L, "PENDING", "DEAL_DESK", "3", 7L, 2, 1);
        RoutingApprovalDto step1Approved = matrixRow(10L, "APPROVED", "DEAL_DESK", "3", 7L, 2, 1);
        RoutingApprovalDto step2Pending = matrixRow(11L, "PENDING", "SALES_VP", "3", 7L, 2, 2);
        RoutingApprovalDto step2Approved = matrixRow(11L, "APPROVED", "SALES_VP", "3", 7L, 2, 2);

        when(routing.getById(10L)).thenReturn(step1Pending);
        when(routing.approve(10L, "step 1 ok")).thenReturn(step1Approved);
        when(routing.getByQuoteId(42L)).thenReturn(List.of(step1Approved, step2Pending));

        service.approveRequest(10L, ApprovalResponseRequest.builder().comments("step 1 ok").build());

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.PENDING);

        when(routing.getById(11L)).thenReturn(step2Pending);
        when(routing.approve(11L, "step 2 ok")).thenReturn(step2Approved);
        when(routing.getByQuoteId(42L)).thenReturn(List.of(step1Approved, step2Approved));

        service.approveRequest(11L, ApprovalResponseRequest.builder().comments("step 2 ok").build());

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    @DisplayName("DRG-1003: stale-version, older-matrix, and CONTRACT_MODIFICATION PENDING rows do not block active final step")
    void staleVersionOlderMatrixAndAmendmentRowsDoNotBlockFinalApproval() {
        Quote quote = quote(QuoteStatus.PENDING_APPROVAL, ApprovalState.PENDING);
        RoutingApprovalDto activeFinalPending = matrixRow(20L, "PENDING", "SALES_VP", "4", 7L, 3, 2);
        RoutingApprovalDto activeFinalApproved = matrixRow(20L, "APPROVED", "SALES_VP", "4", 7L, 3, 2);
        RoutingApprovalDto olderQuoteVersionRow = matrixRow(15L, "PENDING", "DEAL_DESK", "2", 7L, 3, 1);
        RoutingApprovalDto olderMatrixVersionRow = matrixRow(16L, "PENDING", "DEAL_DESK", "4", 7L, 1, 1);
        RoutingApprovalDto amendmentRow = RoutingApprovalDto.builder()
                .id(17L).quoteId("42").status("PENDING").approvalType("CONTRACT_MODIFICATION")
                .approvalTier("CFO").quoteVersion("4").build();

        when(routing.getById(20L)).thenReturn(activeFinalPending);
        when(routing.approve(20L, null)).thenReturn(activeFinalApproved);
        when(routing.getByQuoteId(42L)).thenReturn(List.of(
                activeFinalApproved, olderQuoteVersionRow, olderMatrixVersionRow, amendmentRow));

        service.approveRequest(20L, null);

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
    }

    private static RoutingApprovalDto matrixRow(
            Long id, String status, String tier, String quoteVersion, Long matrixId, int matrixVersion, int step) {
        return RoutingApprovalDto.builder()
                .id(id).quoteId("42").status(status).approvalTier(tier)
                .quoteVersion(quoteVersion).matrixId(matrixId).matrixVersion(matrixVersion).routingStep(step)
                .build();
    }

    private static void assertNotPending(Runnable decision) {
        assertThatThrownBy(decision::run).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo("QUOTE_NOT_PENDING_APPROVAL");
    }

    private Quote quote(QuoteStatus status, ApprovalState state) {
        Quote quote = Quote.builder().quoteNumber("Q-42").status(status).approvalState(state).build();
        quote.setId(42L);
        lenient().when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        return quote;
    }

    private static RoutingApprovalDto row(Long id, String status) {
        return RoutingApprovalDto.builder().id(id).quoteId("42").status(status).approvalTier("DEAL_DESK").build();
    }
}
