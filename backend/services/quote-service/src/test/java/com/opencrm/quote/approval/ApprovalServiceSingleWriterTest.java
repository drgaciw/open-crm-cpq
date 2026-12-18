package com.opencrm.quote.approval;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.client.RoutingApprovalSubmitRequest;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ApprovalService S2C-12 single-writer BFF")
class ApprovalServiceSingleWriterTest {

    @Mock
    private ApprovalRequestRepository approvalRepository;
    @Mock
    private QuoteRepository quoteRepository;
    @Mock
    private ApprovalRoutingClient approvalRoutingClient;

    private ApprovalService approvalService;

    @BeforeEach
    void setUp() {
        // No SecurityContext here, so these single-writer tests run with the dev-only
        // unverified-actor fallback on; actor resolution itself is in ApprovalServiceActorTest.
        approvalService = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository,
                quoteRepository,
                approvalRoutingClient,
                true, org.mockito.Mockito.mock(com.opencrm.quote.ramp.RampScheduleGuard.class)
        );
    }

    @Test
    void pausedBindingDeliveryBlocksBothOldBffDecisionsWithConflict() {
        Quote quote = Quote.builder().quoteNumber("Q-42").status(QuoteStatus.DRAFT).rampScheduleStale(true)
                .pricingWaterfallJson("{\"pricingFingerprint\":\"" + "a".repeat(64) + "\"}").build();
        quote.setId(42L);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(approvalRoutingClient.getById(9L)).thenReturn(RoutingApprovalDto.builder().id(9L).quoteId("42")
                .pricingFingerprint("a".repeat(64)).status("PENDING").build());
        assertThatThrownBy(() -> approvalService.approveRequest(9L, null)).isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo("APPROVAL_SUPERSEDED");
        assertThatThrownBy(() -> approvalService.rejectRequest(9L, null)).isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo("APPROVAL_SUPERSEDED");
        verify(approvalRoutingClient, never()).approve(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.nullable(String.class));
        verify(approvalRoutingClient, never()).reject(any(), any());
        verify(quoteRepository, never()).save(any());
    }

    @Test
    @DisplayName("F-1 a BFF decision on an amendment row is rejected and does not change the quote")
    void amendmentDecisionIsRejected() {
        when(approvalRoutingClient.getById(9L)).thenReturn(RoutingApprovalDto.builder()
                .id(9L)
                .quoteId("42")
                .approvalType("CONTRACT_MODIFICATION")
                .approvalTier("SALES_VP")
                .status("PENDING")
                .build());

        assertThatThrownBy(() -> approvalService.approveRequest(9L, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> approvalService.rejectRequest(9L, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> approvalService.escalateRequest(9L))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(approvalRoutingClient, times(3)).getById(9L);
        verifyNoMoreInteractions(approvalRoutingClient);
        verify(quoteRepository, never()).save(any());
    }

    @Test
    @DisplayName("F-1 the quote inbox omits CONTRACT_MODIFICATION rows")
    void amendmentRowIsOmittedFromTheInbox() {
        when(approvalRoutingClient.getPending()).thenReturn(List.of(
                RoutingApprovalDto.builder().id(1L).quoteId("42").approvalTier("DEAL_DESK")
                        .approvalType("CONTRACT_MODIFICATION").status("PENDING").build(),
                RoutingApprovalDto.builder().id(2L).quoteId("43").approvalTier("DEAL_DESK")
                        .approvalType("QUOTE").status("PENDING").build()));
        when(approvalRepository.findByStatusAndDeletedFalse(ApprovalStatus.PENDING)).thenReturn(List.of());

        List<ApprovalRequestDto> pending = approvalService.getPendingApprovals();

        assertThat(pending).extracting(request -> request.getId()).containsExactly(2L);
    }

    @Test
    @DisplayName("submitForApproval writes routing only — never saves local ApprovalRequest")
    void submitDoesNotDualWriteLocalApprovalRequest() {
        Quote quote = Quote.builder()
                .quoteNumber("Q-100")
                .status(QuoteStatus.DRAFT).approvalTier("DEAL_DESK")
                .build();
        quote.setId(42L);

        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        quote.setVersion(0L);
        when(approvalRoutingClient.getById(9001L)).thenReturn(RoutingApprovalDto.builder().id(9001L)
                .quoteId("42").status("PENDING").approvalTier("DEAL_DESK").requesterId("agent-011").build());
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class)))
                .thenReturn(RoutingApprovalDto.builder()
                        .id(9001L)
                        .uuid("routing-uuid")
                        .quoteId("42")
                        .status("PENDING")
                        .approvalTier("DEAL_DESK")
                        .requesterId("agent-011")
                        .submittedAt(Instant.parse("2026-08-30T12:00:00Z"))
                        .createdAt(Instant.parse("2026-08-30T12:00:00Z"))
                        .build());

        ApprovalRequestDto dto = approvalService.submitForApproval(
                42L,
                ApprovalSubmitRequest.builder().tier(ApprovalTier.DEAL_DESK).expectedVersion(0L).build()
        );

        ArgumentCaptor<RoutingApprovalSubmitRequest> submitCaptor =
                ArgumentCaptor.forClass(RoutingApprovalSubmitRequest.class);
        verify(approvalRoutingClient).submit(submitCaptor.capture());
        assertThat(submitCaptor.getValue().getQuoteId()).isEqualTo("42");
        assertThat(submitCaptor.getValue().getTier()).isEqualTo("DEAL_DESK");

        verify(approvalRepository, never()).save(any());
        verify(approvalRepository, never()).findByIdAndDeletedFalse(any());
        verify(approvalRepository, never()).findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc(any());
        verify(approvalRepository, never()).findByStatusAndDeletedFalse(any());

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.PENDING);
        assertThat(quote.getApprovalTier()).isEqualTo("DEAL_DESK");
        verify(quoteRepository).save(quote);

        assertThat(dto.getId()).isEqualTo(9001L);
        assertThat(dto.getQuoteId()).isEqualTo(42L);
        assertThat(dto.getTier()).isEqualTo(ApprovalTier.DEAL_DESK);
        assertThat(dto.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(dto.getRequestedBy()).isEqualTo("agent-011");
    }

    @Test
    @DisplayName("getPendingApprovals prefers routing and falls back to legacy local without duplicate quote+tier")
    void getPendingDualReadPrefersRouting() {
        when(approvalRoutingClient.getPending()).thenReturn(List.of(
                RoutingApprovalDto.builder()
                        .id(10L)
                        .quoteId("7")
                        .status("PENDING")
                        .approvalTier("DEAL_DESK")
                        .requesterId("r1")
                        .build(),
                RoutingApprovalDto.builder()
                        .id(11L)
                        .quoteId("Q-DISC")
                        .status("PENDING")
                        .approvalTier("MANAGER")
                        .requesterId("r2")
                        .build()
        ));

        ApprovalRequest localSame = ApprovalRequest.builder()
                .quoteId(7L)
                .tier(ApprovalTier.DEAL_DESK)
                .status(ApprovalStatus.PENDING)
                .requestedBy("legacy")
                .build();
        localSame.setId(99L);

        ApprovalRequest localOnly = ApprovalRequest.builder()
                .quoteId(8L)
                .tier(ApprovalTier.CFO)
                .status(ApprovalStatus.PENDING)
                .requestedBy("legacy-only")
                .build();
        localOnly.setId(100L);

        when(approvalRepository.findByStatusAndDeletedFalse(ApprovalStatus.PENDING))
                .thenReturn(List.of(localSame, localOnly));

        List<ApprovalRequestDto> pending = approvalService.getPendingApprovals();

        assertThat(pending).extracting(request -> request.getId()).containsExactly(10L, 100L);
        assertThat(pending).extracting(request -> request.getQuoteId()).containsExactly(7L, 8L);
    }

    @Test
    @DisplayName("a decision on an approval whose quote is gone is refused before approval-routing records it (UAT 2026-11-14)")
    void decisionOnAMissingQuoteNeverReachesRouting() {
        // UAT 2026-11-14: a quote deleted while PENDING_APPROVAL left its routing approval in the inbox.
        // Approving it recorded APPROVED in approval-routing and only then failed with 404 on the quote.
        when(approvalRoutingClient.getById(9001L)).thenReturn(RoutingApprovalDto.builder()
                .id(9001L).quoteId("101").status("PENDING").approvalTier("DEAL_DESK").build());
        when(quoteRepository.findByIdAndDeletedFalse(101L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> approvalService.approveRequest(9001L, null))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> approvalService.rejectRequest(9001L, null))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);

        verify(approvalRoutingClient, never()).approve(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.nullable(String.class));
        verify(approvalRoutingClient, never()).reject(any(), any());
        verify(quoteRepository, never()).save(any());
    }

    @Test
    @DisplayName("approveRequest updates Quote via routing and does not save local ApprovalRequest")
    void approveViaRoutingDoesNotWriteLocal() {
        when(approvalRoutingClient.approve(9001L, "ok"))
                .thenReturn(RoutingApprovalDto.builder()
                        .id(9001L)
                        .quoteId("42")
                        .status("APPROVED")
                        .approvalTier("DEAL_DESK")
                        .approverId("mgr-1")
                        .approvedAt(Instant.parse("2026-08-30T13:00:00Z"))
                        .build());

        Quote quote = Quote.builder()
                .quoteNumber("Q-100")
                .status(QuoteStatus.PENDING_APPROVAL)
                .approvalState(ApprovalState.PENDING)
                .build();
        quote.setId(42L);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);

        ApprovalRequestDto dto = approvalService.approveRequest(
                9001L,
                ApprovalResponseRequest.builder().comments("ok").build()
        );

        verify(approvalRoutingClient).approve(9001L, "ok");
        verify(approvalRepository, never()).save(any());
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
        assertThat(dto.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(dto.getApprover()).isEqualTo("mgr-1");
    }

    @Test
    @DisplayName("H7: flag-off pending read is routing-only — never queries local ApprovalRequest")
    void getPendingWithLegacyFlagOffDoesNotReadLocal() {
        ApprovalService routingOnly = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository,
                quoteRepository,
                approvalRoutingClient,
                false, org.mockito.Mockito.mock(com.opencrm.quote.ramp.RampScheduleGuard.class)
        );
        when(approvalRoutingClient.getPending()).thenReturn(List.of(
                RoutingApprovalDto.builder()
                        .id(10L)
                        .quoteId("7")
                        .status("PENDING")
                        .approvalTier("DEAL_DESK")
                        .requesterId("r1")
                        .build()
        ));

        List<ApprovalRequestDto> pending = routingOnly.getPendingApprovals();

        assertThat(pending).extracting(request -> request.getId()).containsExactly(10L);
        verify(approvalRepository, never()).findByStatusAndDeletedFalse(any());
        verify(approvalRepository, never()).findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc(any());
    }

    @Test
    void historyRetainsDecisionsAndIsolatesQuoteWithLegacyDisabled() {
        ApprovalService routingOnly = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository, quoteRepository, approvalRoutingClient, false, org.mockito.Mockito.mock(com.opencrm.quote.ramp.RampScheduleGuard.class));
        when(approvalRoutingClient.getByQuoteId(42L)).thenReturn(List.of(
                historyRow(1L, "42", "PENDING"),
                historyRow(2L, "42", "APPROVED"),
                historyRow(3L, "42", "REJECTED"),
                historyRow(4L, "99", "PENDING")));

        List<ApprovalRequestDto> history = routingOnly.getByQuoteId(42L);

        assertThat(history).extracting(request -> request.getStatus())
                .containsExactly(ApprovalStatus.PENDING, ApprovalStatus.APPROVED, ApprovalStatus.REJECTED);
        assertThat(history).extracting(request -> request.getQuoteId()).containsOnly(42L);
        verify(approvalRepository, never()).findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc(any());
    }


    @Test
    void historyWithLegacyEnabledPrefersRoutingAndRetainsLocalDecisions() {
        when(approvalRoutingClient.getByQuoteId(42L)).thenReturn(List.of(
                historyRow(1L, "42", "PENDING"), historyRow(2L, "42", "APPROVED"),
                historyRow(3L, "42", "REJECTED")));
        ApprovalRequest duplicateId = ApprovalRequest.builder().id(2L).quoteId(42L)
                .tier(ApprovalTier.DEAL_DESK).status(ApprovalStatus.APPROVED).build();
        ApprovalRequest duplicatePending = ApprovalRequest.builder().id(99L).quoteId(42L)
                .tier(ApprovalTier.DEAL_DESK).status(ApprovalStatus.PENDING).build();
        ApprovalRequest legacyDecision = ApprovalRequest.builder().id(100L).quoteId(42L)
                .tier(ApprovalTier.CFO).status(ApprovalStatus.REJECTED).build();
        when(approvalRepository.findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc(42L))
                .thenReturn(List.of(duplicateId, duplicatePending, legacyDecision));

        assertThat(approvalService.getByQuoteId(42L)).extracting(request -> request.getId())
                .containsExactly(1L, 2L, 3L, 100L);
        verify(approvalRoutingClient, never()).getPending();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void historyFallsBackOnRoutingFailureOnlyWhenLegacyEnabled() {
        BusinessException failure = new BusinessException("unavailable", "APPROVAL_ROUTING_UNAVAILABLE");
        when(approvalRoutingClient.getByQuoteId(42L)).thenThrow(failure);
        ApprovalRequest local = ApprovalRequest.builder().id(100L).quoteId(42L)
                .tier(ApprovalTier.CFO).status(ApprovalStatus.APPROVED).build();
        when(approvalRepository.findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc(42L))
                .thenReturn(List.of(local));

        assertThat(approvalService.getByQuoteId(42L)).extracting(request -> request.getId())
                .containsExactly(100L);
    }

    @Test
    void historyPropagatesRoutingFailureWhenLegacyDisabled() {
        ApprovalService routingOnly = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository, quoteRepository, approvalRoutingClient, false, org.mockito.Mockito.mock(com.opencrm.quote.ramp.RampScheduleGuard.class));
        BusinessException failure = new BusinessException("unavailable", "APPROVAL_ROUTING_UNAVAILABLE");
        when(approvalRoutingClient.getByQuoteId(42L)).thenThrow(failure);

        assertThatThrownBy(() -> routingOnly.getByQuoteId(42L)).isSameAs(failure);
        verify(approvalRepository, never()).findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc(any());
    }

    @Test
    void historyShowsASupersededRequestAndWhatReplacedIt() {
        ApprovalService routingOnly = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRepository, quoteRepository, approvalRoutingClient, false, org.mockito.Mockito.mock(com.opencrm.quote.ramp.RampScheduleGuard.class));
        Instant supersededAt = Instant.parse("2026-09-29T10:15:30Z");
        RoutingApprovalDto superseded = historyRow(1L, "42", "SUPERSEDED");
        superseded.setSupersededBy(2L);
        superseded.setSupersededAt(supersededAt);
        superseded.setReason("Discount exceeds standard threshold");
        when(approvalRoutingClient.getByQuoteId(42L)).thenReturn(List.of(superseded, historyRow(2L, "42", "PENDING")));

        List<ApprovalRequestDto> history = routingOnly.getByQuoteId(42L);

        ApprovalRequestDto replaced = history.get(0);
        assertThat(replaced.getStatus()).isEqualTo(ApprovalStatus.SUPERSEDED);
        assertThat(replaced.getSupersededBy()).isEqualTo(2L);
        assertThat(replaced.getRespondedAt()).isEqualTo(supersededAt);
        assertThat(replaced.getComments()).isEqualTo("Superseded by request 2");
        assertThat(history.get(1).getSupersededBy()).as("only a superseded row names a replacement").isNull();
    }

    @Test
    @DisplayName("reject returns the quote to Draft and keeps the approval outcome REJECTED")
    void rejectReturnsQuoteToDraft() {
        Quote quote = Quote.builder().quoteNumber("Q-100").status(QuoteStatus.PENDING_APPROVAL)
                .approvalState(ApprovalState.PENDING).build();
        quote.setId(42L);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(approvalRoutingClient.getById(9001L)).thenReturn(RoutingApprovalDto.builder()
                .id(9001L).quoteId("42").status("PENDING").approvalTier("DEAL_DESK").build());
        when(approvalRoutingClient.reject(9001L, "too steep")).thenReturn(RoutingApprovalDto.builder()
                .id(9001L).quoteId("42").status("REJECTED").approvalTier("DEAL_DESK")
                .decisionComment("too steep").rejectionReason("too steep").build());

        ApprovalRequestDto dto = approvalService.rejectRequest(9001L,
                ApprovalResponseRequest.builder().comments("too steep").build());

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.REJECTED);
        assertThat(dto.getComments()).isEqualTo("too steep");
        assertThat(dto.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        verify(approvalRepository, never()).save(any());
    }

    @Test
    @DisplayName("escalate keeps the quote pending and projects the next tier")
    void escalateProjectsNextTier() {
        Quote quote = Quote.builder().quoteNumber("Q-100").status(QuoteStatus.PENDING_APPROVAL)
                .approvalState(ApprovalState.PENDING).approvalTier("DEAL_DESK").build();
        quote.setId(42L);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(approvalRoutingClient.getById(9001L)).thenReturn(RoutingApprovalDto.builder()
                .id(9001L).quoteId("42").status("PENDING").approvalTier("DEAL_DESK").build());
        when(approvalRoutingClient.escalate(9001L)).thenReturn(RoutingApprovalDto.builder()
                .id(9001L).quoteId("42").status("PENDING").approvalTier("SALES_VP")
                .escalatedFromTier("DEAL_DESK").build());

        ApprovalRequestDto dto = approvalService.escalateRequest(9001L);

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.PENDING);
        assertThat(quote.getApprovalTier()).isEqualTo("SALES_VP");
        assertThat(dto.getTier()).isEqualTo(ApprovalTier.SALES_VP);
        verify(approvalRepository, never()).save(any());
    }

    @Test
    @DisplayName("DRG-1005: toDtoFromRouting preserves slaDeadline, escalatedFromTier, escalatedAt, and escalationPath")
    void toDtoFromRoutingPreservesSlaAndEscalationMetadata() {
        Instant slaDeadline = Instant.parse("2026-12-10T18:00:00Z");
        Instant escalatedAt = Instant.parse("2026-12-09T18:00:00Z");
        RoutingApprovalDto escalated = RoutingApprovalDto.builder()
                .id(77L)
                .quoteId("42")
                .status("PENDING")
                .approvalTier("SALES_VP")
                .slaDeadline(slaDeadline)
                .escalatedFromTier("DEAL_DESK")
                .escalatedAt(escalatedAt)
                .escalationPath("DEAL_DESK->SALES_VP->CFO")
                .build();
        when(approvalRoutingClient.getByQuoteId(42L)).thenReturn(List.of(escalated));
        when(approvalRepository.findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc(42L)).thenReturn(List.of());

        List<ApprovalRequestDto> rows = approvalService.getByQuoteId(42L);

        assertThat(rows).singleElement().satisfies(dto -> {
            assertThat(dto.getId()).isEqualTo(77L);
            assertThat(dto.getTier()).isEqualTo(ApprovalTier.SALES_VP);
            assertThat(dto.getSlaDeadline()).isEqualTo(slaDeadline);
            assertThat(dto.getEscalatedFromTier()).isEqualTo("DEAL_DESK");
            assertThat(dto.getEscalatedAt()).isEqualTo(escalatedAt);
            assertThat(dto.getEscalationPath()).isEqualTo("DEAL_DESK->SALES_VP->CFO");
        });
    }

    @Test
    @DisplayName("DRG-1005: approving an SLA-escalated row syncs stale quote.approvalTier and preserves SLA metadata")
    void approveSlaEscalatedRowSyncsStaleQuoteTier() {
        Instant slaDeadline = Instant.parse("2026-12-10T18:00:00Z");
        Instant escalatedAt = Instant.parse("2026-12-09T18:00:00Z");
        Quote quote = Quote.builder()
                .quoteNumber("Q-100")
                .status(QuoteStatus.PENDING_APPROVAL)
                .approvalState(ApprovalState.PENDING)
                .approvalTier("DEAL_DESK")
                .build();
        quote.setId(42L);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);

        RoutingApprovalDto livePending = RoutingApprovalDto.builder()
                .id(9001L)
                .quoteId("42")
                .status("PENDING")
                .approvalTier("SALES_VP")
                .slaDeadline(slaDeadline)
                .escalatedFromTier("DEAL_DESK")
                .escalatedAt(escalatedAt)
                .escalationPath("DEAL_DESK->SALES_VP->CFO")
                .build();
        RoutingApprovalDto approved = RoutingApprovalDto.builder()
                .id(9001L)
                .quoteId("42")
                .status("APPROVED")
                .approvalTier("SALES_VP")
                .approverId("vp-oid")
                .approvedAt(Instant.parse("2026-12-09T19:00:00Z"))
                .slaDeadline(slaDeadline)
                .escalatedFromTier("DEAL_DESK")
                .escalatedAt(escalatedAt)
                .escalationPath("DEAL_DESK->SALES_VP->CFO")
                .build();
        when(approvalRoutingClient.getById(9001L)).thenReturn(livePending);
        when(approvalRoutingClient.approve(9001L, "approved after SLA escalation")).thenReturn(approved);
        when(approvalRoutingClient.getByQuoteId(42L)).thenReturn(List.of(approved));

        ApprovalRequestDto dto = approvalService.approveRequest(
                9001L,
                ApprovalResponseRequest.builder().comments("approved after SLA escalation").build());

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
        assertThat(quote.getApprovalTier()).isEqualTo("SALES_VP");
        assertThat(dto.getTier()).isEqualTo(ApprovalTier.SALES_VP);
        assertThat(dto.getSlaDeadline()).isEqualTo(slaDeadline);
        assertThat(dto.getEscalatedFromTier()).isEqualTo("DEAL_DESK");
        assertThat(dto.getEscalatedAt()).isEqualTo(escalatedAt);
        assertThat(dto.getEscalationPath()).isEqualTo("DEAL_DESK->SALES_VP->CFO");
    }

    @Test
    @DisplayName("DRG-1005: rejecting an SLA-escalated row syncs stale quote.approvalTier and preserves SLA metadata")
    void rejectSlaEscalatedRowSyncsStaleQuoteTier() {
        Instant slaDeadline = Instant.parse("2026-12-10T18:00:00Z");
        Instant escalatedAt = Instant.parse("2026-12-09T18:00:00Z");
        Quote quote = Quote.builder()
                .quoteNumber("Q-100")
                .status(QuoteStatus.PENDING_APPROVAL)
                .approvalState(ApprovalState.PENDING)
                .approvalTier("DEAL_DESK")
                .build();
        quote.setId(42L);
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);

        when(approvalRoutingClient.getById(9001L)).thenReturn(RoutingApprovalDto.builder()
                .id(9001L).quoteId("42").status("PENDING").approvalTier("SALES_VP")
                .slaDeadline(slaDeadline).escalatedFromTier("DEAL_DESK").escalatedAt(escalatedAt)
                .escalationPath("DEAL_DESK->SALES_VP->CFO").build());
        when(approvalRoutingClient.reject(9001L, "margin too low")).thenReturn(RoutingApprovalDto.builder()
                .id(9001L).quoteId("42").status("REJECTED").approvalTier("SALES_VP")
                .approverId("vp-oid").decisionComment("margin too low")
                .slaDeadline(slaDeadline).escalatedFromTier("DEAL_DESK").escalatedAt(escalatedAt)
                .escalationPath("DEAL_DESK->SALES_VP->CFO").build());

        ApprovalRequestDto dto = approvalService.rejectRequest(
                9001L,
                ApprovalResponseRequest.builder().comments("margin too low").build());

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.REJECTED);
        assertThat(quote.getApprovalTier()).isEqualTo("SALES_VP");
        assertThat(dto.getTier()).isEqualTo(ApprovalTier.SALES_VP);
        assertThat(dto.getSlaDeadline()).isEqualTo(slaDeadline);
        assertThat(dto.getEscalatedFromTier()).isEqualTo("DEAL_DESK");
        assertThat(dto.getEscalatedAt()).isEqualTo(escalatedAt);
        assertThat(dto.getEscalationPath()).isEqualTo("DEAL_DESK->SALES_VP->CFO");
    }

    private RoutingApprovalDto historyRow(Long id, String quoteId, String status) {
        return RoutingApprovalDto.builder().id(id).quoteId(quoteId).status(status)
                .approvalTier("DEAL_DESK").build();
    }
}
