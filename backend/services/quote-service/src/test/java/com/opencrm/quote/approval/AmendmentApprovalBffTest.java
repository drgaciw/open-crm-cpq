package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.AmendmentRoutingView;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Amendment approval quote BFF")
class AmendmentApprovalBffTest {

    private static final String TENANT = "tenant-a";
    private static final String ACCOUNT = "acct-1";

    @Mock
    private QuoteRepository quotes;
    @Mock
    private ApprovalRoutingClient routing;
    @Mock
    private CurrentActor currentActor;
    @InjectMocks
    private AmendmentApprovalBff bff;

    private String approver;

    @BeforeEach
    void signIn() {
        approver = TestCallers.signInUserInTenant("vp", TENANT, ACCOUNT, "SalesVP");
    }

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("approve records the verified user and does not take an approver from the caller")
    void approveUsesTheToken() {
        visibleQuote();
        AmendmentRoutingView row = row(approver + "-other");
        when(routing.listAmendmentApprovals("7")).thenReturn(List.of(row));
        AmendmentRoutingView granted = AmendmentRoutingView.builder()
                .id(9L).quoteId("7").approvalType("CONTRACT_MODIFICATION").approvalTier("SALES_VP")
                .approverId(approver).build();
        when(routing.approveAmendment(9L, "ok", approver)).thenReturn(granted);

        AmendmentRoutingView approved = bff.approve(7L, 9L, "ok");

        assertThat(approved.getApproverId()).isEqualTo(approver);
        verify(routing).approveAmendment(9L, "ok", approver);
    }

    @Test
    @DisplayName("missing, cross-tenant and cross-account quotes are the same 404")
    void hiddenQuotesAreNotFound() {
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, TENANT)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> bff.approve(7L, 9L, "ok")).isInstanceOf(ResourceNotFoundException.class);
        verify(routing, never()).listAmendmentApprovals(org.mockito.ArgumentMatchers.any());

        Quote otherAccount = quote();
        otherAccount.setCustomerExternalId("acct-2");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, TENANT)).thenReturn(Optional.of(otherAccount));
        assertThatThrownBy(() -> bff.reject(7L, 9L, "no", null))
                .isInstanceOf(ResourceNotFoundException.class);

        TestCallers.signInUserInTenant("other", "tenant-b", ACCOUNT, "SalesVP");
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-b")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> bff.list(7L)).isInstanceOf(ResourceNotFoundException.class);
        verify(routing, never()).approveAmendment(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("a DealDesk user on a SALES_VP row is refused, and the decision is not sent")
    void dealDeskCannotDecideSalesVp() {
        TestCallers.signInUserInTenant("desk", TENANT, ACCOUNT, "DealDesk");
        visibleQuote();
        when(routing.listAmendmentApprovals("7")).thenReturn(List.of(row(TestTokens.oidOf("seller"))));

        assertThatThrownBy(() -> bff.approve(7L, 9L, "ok"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException denied = (BusinessException) ex;
                    assertThat(denied.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(denied.getErrorCode()).isEqualTo("INSUFFICIENT_APPROVAL_TIER");
                });
        verify(routing, never()).approveAmendment(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(routing, never()).rejectAmendment(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("self-approve and self-reject stay forbidden")
    void selfDecisionForbidden() {
        visibleQuote();
        AmendmentRoutingView own = row(approver);
        when(routing.listAmendmentApprovals("7")).thenReturn(List.of(own));
        when(routing.approveAmendment(9L, "ok", approver))
                .thenThrow(new BusinessException("self", HttpStatus.FORBIDDEN, "SELF_APPROVAL_FORBIDDEN"));
        when(routing.rejectAmendment(9L, "no", null, approver))
                .thenThrow(new BusinessException("self", HttpStatus.FORBIDDEN, "SELF_APPROVAL_FORBIDDEN"));

        assertThatThrownBy(() -> bff.approve(7L, 9L, "ok"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("SELF_APPROVAL_FORBIDDEN");
        assertThatThrownBy(() -> bff.reject(7L, 9L, "no", null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("SELF_APPROVAL_FORBIDDEN");
    }

    @Test
    @DisplayName("a quote-read failure from approval-routing stays a 502")
    void quoteReadFailureStaysBadGateway() {
        visibleQuote();
        when(routing.listAmendmentApprovals("7")).thenReturn(List.of(row(TestTokens.oidOf("seller"))));
        when(routing.approveAmendment(9L, null, approver))
                .thenThrow(new BusinessException("Quote read is unavailable", HttpStatus.BAD_GATEWAY, "QUOTE_READ_FAILED"));

        assertThatThrownBy(() -> bff.approve(7L, 9L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException failure = (BusinessException) ex;
                    assertThat(failure.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(failure.getErrorCode()).isEqualTo("QUOTE_READ_FAILED");
                });
    }

    @Test
    @DisplayName("DRG-1006: approving or rejecting an amendment approval never flips quote.status to APPROVED or DRAFT")
    void amendmentDecisionsNeverMutateQuoteStatus() {
        Quote inReview = quote();
        inReview.setStatus(com.opencrm.quote.quote.QuoteStatus.IN_REVIEW);
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, TENANT)).thenReturn(Optional.of(inReview));
        AmendmentRoutingView pending = row(TestTokens.oidOf("seller"));
        when(routing.listAmendmentApprovals("7")).thenReturn(List.of(pending));
        when(routing.approveAmendment(9L, "ok", approver)).thenReturn(AmendmentRoutingView.builder()
                .id(9L).quoteId("7").approvalType("CONTRACT_MODIFICATION").status("APPROVED")
                .approvalTier("SALES_VP").approverId(approver).build());
        when(routing.rejectAmendment(9L, "margin", "fix it", approver)).thenReturn(AmendmentRoutingView.builder()
                .id(9L).quoteId("7").approvalType("CONTRACT_MODIFICATION").status("REJECTED")
                .approvalTier("SALES_VP").approverId(approver).build());

        AmendmentRoutingView approved = bff.approve(7L, 9L, "ok");
        assertThat(approved.getStatus()).isEqualTo("APPROVED");
        assertThat(inReview.getStatus()).isEqualTo(com.opencrm.quote.quote.QuoteStatus.IN_REVIEW);

        AmendmentRoutingView rejected = bff.reject(7L, 9L, "margin", "fix it");
        assertThat(rejected.getStatus()).isEqualTo("REJECTED");
        assertThat(inReview.getStatus()).isEqualTo(com.opencrm.quote.quote.QuoteStatus.IN_REVIEW);

        verify(quotes, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("DRG-1006: SalesVP cannot reject a CFO amendment row (server-side tier check)")
    void salesVpCannotRejectCfoAmendmentRow() {
        visibleQuote();
        AmendmentRoutingView cfoRow = AmendmentRoutingView.builder()
                .id(9L).quoteId("7").approvalType("CONTRACT_MODIFICATION").status("PENDING")
                .approvalTier("CFO").requesterId(TestTokens.oidOf("seller")).build();
        when(routing.listAmendmentApprovals("7")).thenReturn(List.of(cfoRow));

        assertThatThrownBy(() -> bff.reject(7L, 9L, "too steep", null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo("INSUFFICIENT_APPROVAL_TIER");
                });
        verify(routing, never()).rejectAmendment(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("DRG-1035: null/zero/negative/malformed quoteIds return 400 INVALID_AMENDMENT_APPROVAL_REQUEST before DB or routing")
    void rejectsNonPositiveAndMalformedQuoteIdsBeforeDbOrRouting() {
        for (Long badId : new Long[]{null, 0L, -1L, -99L}) {
            assertThatThrownBy(() -> bff.list(badId))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo("INVALID_AMENDMENT_APPROVAL_REQUEST");
                    });
            assertThatThrownBy(() -> bff.approve(badId, 9L, "ok"))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo("INVALID_AMENDMENT_APPROVAL_REQUEST");
                    });
            assertThatThrownBy(() -> bff.reject(badId, 9L, "reason", null))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo("INVALID_AMENDMENT_APPROVAL_REQUEST");
                    });
        }

        for (String badRaw : new String[]{null, "", " ", "abc", "0", "-1", "01", "../123", "123;drop", "12 34", "9".repeat(65)}) {
            assertThatThrownBy(() -> AmendmentApprovalBff.parseValidQuoteId(badRaw))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo("INVALID_AMENDMENT_APPROVAL_REQUEST");
                    });
        }
        assertThat(AmendmentApprovalBff.parseValidQuoteId("7")).isEqualTo(7L);

        verify(quotes, never()).findByIdAndTenantIdAndDeletedFalse(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
        verify(routing, never()).listAmendmentApprovals(org.mockito.ArgumentMatchers.any());
        verify(routing, never()).approveAmendment(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(routing, never()).rejectAmendment(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    private void visibleQuote() {
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, TENANT)).thenReturn(Optional.of(quote()));
    }

    private static Quote quote() {
        Quote quote = new Quote();
        quote.setId(7L);
        quote.setTenantId(TENANT);
        quote.setCustomerExternalId(ACCOUNT);
        return quote;
    }

    private static AmendmentRoutingView row(String requester) {
        return AmendmentRoutingView.builder()
                .id(9L)
                .quoteId("7")
                .approvalType("CONTRACT_MODIFICATION")
                .status("PENDING")
                .approvalTier("SALES_VP")
                .requesterId(requester)
                .build();
    }
}
