package com.opencrm.approval.amendment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.AmendmentApprovalView;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.service.ApprovalDecisionEventPublisher;
import com.opencrm.approval.service.ApprovalHistoryRecorder;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ApprovalGrantedEvent;
import com.opencrm.common.event.dto.ApprovalRejected;
import com.opencrm.common.event.dto.ApprovalRejectedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-560 AmendmentApprovalService unit tests")
class AmendmentApprovalServiceTest {

    private static final String TENANT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String OTHER_TENANT = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String SELLER_OID = "11111111-1111-4111-8111-111111111111";
    private static final String VP_OID = "22222222-2222-4222-8222-222222222222";

    private ApprovalRequestRepository repository;
    private CurrentActor currentActor;
    private AmendmentQuoteFactsSource quoteFacts;
    private AmendmentApprovalService service;
    private AtomicLong idSeq;

    @BeforeEach
    void setUp() {
        repository = mock(ApprovalRequestRepository.class);
        currentActor = mock(CurrentActor.class);
        quoteFacts = mock(AmendmentQuoteFactsSource.class);
        idSeq = new AtomicLong(100L);
        service = new AmendmentApprovalService(repository, currentActor, quoteFacts);
        service.setClock(Clock.fixed(Instant.parse("2026-10-01T12:00:00Z"), ZoneOffset.UTC));
        when(currentActor.caller()).thenReturn(Optional.empty());
        when(currentActor.unverifiedCallersAllowed()).thenReturn(true);
        when(quoteFacts.find(any())).thenAnswer(inv -> Optional.of(facts(inv.getArgument(0), false, false, null, null)));

        when(repository.saveAndFlush(any(ApprovalRequest.class))).thenAnswer(inv -> {
            ApprovalRequest req = inv.getArgument(0);
            if (req.getId() == null) {
                req.setId(idSeq.incrementAndGet());
            }
            return req;
        });
        when(repository.save(any(ApprovalRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findScopedByQuoteId(any(), any(), any())).thenReturn(List.of());
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
        TestCallers.clear();
    }

    @Test
    @DisplayName("creates ZERO rows when the persisted quote has no OQ17 trigger, even if the body says otherwise")
    void noTriggerWritesZeroRows() {
        EvaluateAndSubmitRequest req = new EvaluateAndSubmitRequest(
                "Q-100", TENANT, SELLER_OID, "1", "USD",
                true, true, BigDecimal.ZERO, new BigDecimal("999999"), true, null);

        EvaluateAndSubmitResponse resp = service.evaluateAndSubmit(req);
        assertThat(resp.approvalRequired()).isFalse();
        assertThat(resp.approvalRef()).isNull();
        assertThat(resp.approvalId()).isNull();
        assertThat(resp.breachTypes()).isEmpty();
        verify(repository, never()).saveAndFlush(any());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("routes server OVERRIDE -> SALES_VP, BACKDATING/ARR_DELTA -> DEAL_DESK, and fails closed 422 FINANCE_THRESHOLD_REQUIRED")
    void oq17TriggerMatrixAndFinanceThresholdRequired() {
        when(quoteFacts.find("Q-101")).thenReturn(Optional.of(
                facts("Q-101", false, false, new BigDecimal("25000"), null)));
        // Persisted ARR delta with no policy threshold -> 422. The body's threshold is not used.
        EvaluateAndSubmitRequest missingThreshold = new EvaluateAndSubmitRequest(
                "Q-101", TENANT, SELLER_OID, "1", "USD",
                false, false, BigDecimal.ZERO, new BigDecimal("999999"), false, null);
        assertThatThrownBy(() -> service.evaluateAndSubmit(missingThreshold))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentApprovalService.FINANCE_THRESHOLD_REQUIRED);
                });

        when(quoteFacts.find("Q-102")).thenReturn(Optional.of(
                facts("Q-102", false, true, new BigDecimal("-30000"), new BigDecimal("25000"))));
        // Body says no backdating, a zero delta and a huge threshold. The server facts govern.
        EvaluateAndSubmitRequest dealDeskReq = new EvaluateAndSubmitRequest(
                "Q-102", TENANT, SELLER_OID, "2", "USD",
                false, false, BigDecimal.ZERO, new BigDecimal("999999"), false, "Backdated change");
        EvaluateAndSubmitResponse dealDeskResp = service.evaluateAndSubmit(dealDeskReq);
        assertThat(dealDeskResp.approvalRequired()).isTrue();
        assertThat(dealDeskResp.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_DEAL_DESK);
        assertThat(dealDeskResp.approvalRef()).isEqualTo("APR-101");
        assertThat(dealDeskResp.breachTypes()).containsExactly("BACKDATING", "ARR_DELTA_ABOVE_THRESHOLD");

        when(quoteFacts.find("Q-103")).thenReturn(Optional.of(
                facts("Q-103", true, true, null, null)));
        EvaluateAndSubmitRequest overrideReq = new EvaluateAndSubmitRequest(
                "Q-103", TENANT, SELLER_OID, "3", "USD",
                false, false, null, null, false, "Override + backdating");
        EvaluateAndSubmitResponse overrideResp = service.evaluateAndSubmit(overrideReq);
        assertThat(overrideResp.approvalRequired()).isTrue();
        assertThat(overrideResp.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_SALES_VP);
        assertThat(overrideResp.breachTypes()).containsExactly("OVERRIDE", "BACKDATING");
    }

    @Test
    @DisplayName("approve refuses self-approval with 403 SELF_APPROVAL_FORBIDDEN and approves for distinct authorized tier")
    void selfApprovalRefusedAndAuthorizedTierApproved() {
        ApprovalRequest pending = ApprovalRequest.builder()
                .quoteId("Q-200")
                .tenantId(TENANT)
                .lineId(null)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_SALES_VP)
                .requesterId(SELLER_OID)
                .build();
        pending.setId(55L);
        when(repository.findById(55L)).thenReturn(Optional.of(pending));

        // Same user trying to approve own amendment -> 403 SELF_APPROVAL_FORBIDDEN
        Set<String> salesVpAuth = Set.of(EntraRoleAuthorities.authorityFor("SalesVP"));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                SELLER_OID, null, List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor("SalesVP")))));
        when(currentActor.caller()).thenReturn(Optional.of(new Caller.User(SELLER_OID, salesVpAuth)));

        assertThatThrownBy(() -> service.approve(55L, "LGTM"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentApprovalService.SELF_APPROVAL_FORBIDDEN);
                });

        // Distinct SalesVP approves cleanly
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                VP_OID, null, List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor("SalesVP")))));
        when(currentActor.caller()).thenReturn(Optional.of(new Caller.User(VP_OID, salesVpAuth)));

        AmendmentApprovalView approved = service.approve(55L, "Approved by VP");
        assertThat(approved.status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.approverId()).isEqualTo(VP_OID);
        assertThat(approved.lineId()).isNull();
        assertThat(approved.approvalType()).isEqualTo(ApprovalType.CONTRACT_MODIFICATION);
    }

    @Test
    @DisplayName("supersedePendingOnRevision transitions PENDING -> SUPERSEDED while leaving APPROVED untouched")
    void supersedePendingLeavesApprovedUntouched() {
        ApprovalRequest pending = ApprovalRequest.builder()
                .quoteId("Q-300")
                .tenantId(TENANT)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_DEAL_DESK)
                .requesterId(SELLER_OID)
                .build();
        pending.setId(71L);

        ApprovalRequest approved = ApprovalRequest.builder()
                .quoteId("Q-300")
                .tenantId(TENANT)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.APPROVED)
                .approvalTier(AmendmentApprovalService.TIER_SALES_VP)
                .requesterId(SELLER_OID)
                .approverId(VP_OID)
                .build();
        approved.setId(70L);

        when(repository.findScopedByQuoteId("Q-300", TENANT, null)).thenReturn(List.of(pending, approved));

        SupersedePendingResponse resp = service.supersedePendingOnRevision(TENANT, "Q-300", "rev-2");
        assertThat(resp.supersededCount()).isEqualTo(1);
        assertThat(resp.supersededIds()).containsExactly(71L);
        assertThat(pending.getStatus()).isEqualTo(ApprovalStatus.SUPERSEDED);
        assertThat(pending.getSupersededBy()).isEqualTo(71L);
        assertThat(pending.getSupersededAt()).isNotNull();
        assertThat(approved.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.getSupersededBy()).isNull();
    }

    @Test
    @DisplayName("F-2 rejects a non-GUID actingUserId and a user token")
    void nonGuidRequesterAndUserTokenRefused() {
        EvaluateAndSubmitRequest badId = new EvaluateAndSubmitRequest(
                "Q-100", TENANT, "seller@example.com", "1", "USD",
                true, true, new BigDecimal("1"), new BigDecimal("1"), true, null);
        assertThatThrownBy(() -> service.evaluateAndSubmit(badId))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo("INVALID_ACTING_USER");
                });
        verify(quoteFacts, never()).find(any());

        when(currentActor.caller()).thenReturn(Optional.of(new Caller.User(SELLER_OID, Set.of())));
        when(currentActor.unverifiedCallersAllowed()).thenReturn(false);
        EvaluateAndSubmitRequest asUser = new EvaluateAndSubmitRequest(
                "Q-100", TENANT, SELLER_OID, "1", "USD",
                false, false, null, null, false, null);
        assertThatThrownBy(() -> service.evaluateAndSubmit(asUser))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SERVICE_CALLER_REQUIRED");
                });
    }

    @Test
    @DisplayName("F-2 forbids the requester from rejecting their own amendment")
    void selfRejectForbidden() {
        ApprovalRequest pending = ApprovalRequest.builder()
                .quoteId("Q-200")
                .tenantId(TENANT)
                .lineId(null)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_DEAL_DESK)
                .requesterId(SELLER_OID)
                .build();
        pending.setId(56L);
        when(repository.findById(56L)).thenReturn(Optional.of(pending));

        Set<String> dealDesk = Set.of(EntraRoleAuthorities.authorityFor("DealDesk"));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                SELLER_OID, null, List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor("DealDesk")))));
        when(currentActor.caller()).thenReturn(Optional.of(new Caller.User(SELLER_OID, dealDesk)));

        assertThatThrownBy(() -> service.reject(56L, "no", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentApprovalService.SELF_APPROVAL_FORBIDDEN);
                });
        assertThat(pending.getStatus()).isEqualTo(ApprovalStatus.PENDING);

        when(currentActor.caller()).thenReturn(Optional.of(new Caller.User(VP_OID, dealDesk)));
        AmendmentApprovalView rejected = service.reject(56L, "no", "desk");
        assertThat(rejected.status()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(rejected.approverId()).isEqualTo(VP_OID);
    }

    @Test
    @DisplayName("F-3 returns the same 404 for a missing quote and a quote in another tenant")
    void missingAndCrossTenantQuoteAreNotFound() {
        when(quoteFacts.find("Q-missing")).thenReturn(Optional.empty());
        EvaluateAndSubmitRequest missing = new EvaluateAndSubmitRequest(
                "Q-missing", TENANT, SELLER_OID, "1", "USD",
                true, false, null, null, false, null);
        assertThatThrownBy(() -> service.evaluateAndSubmit(missing))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(ex -> assertThat(((ResourceNotFoundException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(repository, never()).saveAndFlush(any());

        when(quoteFacts.find("Q-other")).thenReturn(Optional.of(new AmendmentQuoteFacts(
                OTHER_TENANT, "USD", "1", true, true, new BigDecimal("999"), false, new BigDecimal("1"))));
        EvaluateAndSubmitRequest cross = new EvaluateAndSubmitRequest(
                "Q-other", TENANT, SELLER_OID, "1", "USD",
                true, true, new BigDecimal("999"), new BigDecimal("1"), true, null);
        assertThatThrownBy(() -> service.evaluateAndSubmit(cross))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(ex -> assertThat(((ResourceNotFoundException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("F-3 an amendment whose ARR delta cannot be computed requires DEAL_DESK")
    void unknownArrDeltaRequiresDealDesk() {
        when(quoteFacts.find("Q-unknown")).thenReturn(Optional.of(new AmendmentQuoteFacts(
                TENANT, "USD", "1", false, false, null, true, null)));
        EvaluateAndSubmitRequest request = new EvaluateAndSubmitRequest(
                "Q-unknown", TENANT, SELLER_OID, "1", "USD",
                false, false, BigDecimal.ZERO, new BigDecimal("999999"), false, null);

        EvaluateAndSubmitResponse response = service.evaluateAndSubmit(request);

        assertThat(response.approvalRequired()).isTrue();
        assertThat(response.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_DEAL_DESK);
        assertThat(response.breachTypes()).containsExactly(AmendmentApprovalService.BREACH_ARR_UNKNOWN);
    }

    @Test
    @DisplayName("a service caller must name a different GUID approver")
    void serviceCallerApproverIsChecked() {
        when(currentActor.caller()).thenReturn(Optional.of(new Caller.Service("quote-service", Set.of())));
        when(currentActor.unverifiedCallersAllowed()).thenReturn(false);
        ApprovalRequest pending = ApprovalRequest.builder()
                .quoteId("Q-200")
                .tenantId(TENANT)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_DEAL_DESK)
                .requesterId(SELLER_OID)
                .build();
        pending.setId(55L);
        when(repository.findById(55L)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> service.approve(55L, "ok", "not-a-guid"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_ACTING_USER"));
        assertThatThrownBy(() -> service.approve(55L, "ok", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_ACTING_USER"));
        assertThatThrownBy(() -> service.approve(55L, "ok", SELLER_OID))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(AmendmentApprovalService.SELF_APPROVAL_FORBIDDEN));
        assertThatThrownBy(() -> service.reject(55L, "no", null, SELLER_OID))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(AmendmentApprovalService.SELF_APPROVAL_FORBIDDEN));
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("F-3 approve and reject return the same 404 for missing, cross-tenant, and cross-account ids")
    void decisionNotFoundIsIdentical() {
        String dealDesk = EntraRoleAuthorities.authorityFor("DealDesk");
        when(currentActor.caller()).thenReturn(Optional.of(new Caller.User(VP_OID, Set.of(dealDesk))));
        when(currentActor.unverifiedCallersAllowed()).thenReturn(false);

        TestCallers.signInUserInTenant("vp", TENANT, null, "DealDesk");
        when(repository.findScopedById(eq(404L), eq(TENANT), isNull()))
                .thenReturn(Optional.empty());
        assertNotFound(() -> service.approve(404L, "ok"));
        assertNotFound(() -> service.reject(404L, "no", null));

        TestCallers.signInUserInTenant("other-tenant", OTHER_TENANT, null, "DealDesk");
        when(repository.findScopedById(eq(55L), eq(OTHER_TENANT), isNull()))
                .thenReturn(Optional.empty());
        assertNotFound(() -> service.approve(55L, "ok"));
        assertNotFound(() -> service.reject(55L, "no", null));

        TestCallers.signInUserInTenant("other-account", TENANT, "acct-b", "DealDesk");
        when(repository.findScopedById(55L, TENANT, "acct-b")).thenReturn(Optional.empty());
        assertNotFound(() -> service.approve(55L, "ok"));
        assertNotFound(() -> service.reject(55L, "no", null));

        // DRG-1001: an amendment row without accountId (legacy/null) answers identical 404 to an account-scoped caller
        when(repository.findScopedById(56L, TENANT, "acct-b")).thenReturn(Optional.empty());
        assertNotFound(() -> service.approve(56L, "ok"));
        assertNotFound(() -> service.reject(56L, "no", null));
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("DRG-1036: approve and reject append BC-20 AuditTrailService entries with structured metadata")
    void approveAndRejectAppendBc20AuditEntries() {
        AuditTrailService auditTrail = mock(AuditTrailService.class);
        AmendmentApprovalService auditedService = new AmendmentApprovalService(
                repository, currentActor, quoteFacts, auditTrail, new ObjectMapper());
        auditedService.setClock(Clock.fixed(Instant.parse("2026-10-01T12:00:00Z"), ZoneOffset.UTC));

        when(currentActor.caller()).thenReturn(Optional.of(new Caller.Service("quote-service",
                Set.of(EntraRoleAuthorities.authorityFor("Internal.Invoke")))));
        when(currentActor.unverifiedCallersAllowed()).thenReturn(false);

        ApprovalRequest pendingApprove = ApprovalRequest.builder()
                .quoteId("Q-AUD-1")
                .tenantId(TENANT)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_SALES_VP)
                .requesterId(SELLER_OID)
                .build();
        pendingApprove.setId(701L);
        when(repository.findById(701L)).thenReturn(Optional.of(pendingApprove));

        auditedService.approve(701L, "Looks good", VP_OID);

        ApprovalRequest pendingReject = ApprovalRequest.builder()
                .quoteId("Q-AUD-2")
                .tenantId(TENANT)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_DEAL_DESK)
                .requesterId(SELLER_OID)
                .build();
        pendingReject.setId(702L);
        when(repository.findById(702L)).thenReturn(Optional.of(pendingReject));

        auditedService.reject(702L, "Exceeds policy", "Revise pricing", VP_OID);

        ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrail, org.mockito.Mockito.times(2)).append(captor.capture());
        List<AppendAuditEntryCommand> entries = captor.getAllValues();

        AppendAuditEntryCommand approvedEntry = entries.get(0);
        assertThat(approvedEntry.tenantId()).isEqualTo(TENANT);
        assertThat(approvedEntry.aggregateType()).isEqualTo(AmendmentApprovalService.AUDIT_AGGREGATE_TYPE);
        assertThat(approvedEntry.aggregateId()).isEqualTo("701");
        assertThat(approvedEntry.principal()).isEqualTo(VP_OID);
        assertThat(approvedEntry.action()).isEqualTo(AmendmentApprovalService.AUDIT_ACTION_APPROVED);
        assertThat(approvedEntry.details())
                .contains("\"quoteId\":\"Q-AUD-1\"")
                .contains("\"approvalTier\":\"SALES_VP\"")
                .contains("\"deciderId\":\"" + VP_OID + "\"")
                .contains("\"serviceClientId\":\"service:quote-service\"")
                .contains("\"comment\":\"Looks good\"");

        AppendAuditEntryCommand rejectedEntry = entries.get(1);
        assertThat(rejectedEntry.tenantId()).isEqualTo(TENANT);
        assertThat(rejectedEntry.aggregateType()).isEqualTo(AmendmentApprovalService.AUDIT_AGGREGATE_TYPE);
        assertThat(rejectedEntry.aggregateId()).isEqualTo("702");
        assertThat(rejectedEntry.principal()).isEqualTo(VP_OID);
        assertThat(rejectedEntry.action()).isEqualTo(AmendmentApprovalService.AUDIT_ACTION_REJECTED);
        assertThat(rejectedEntry.details())
                .contains("\"quoteId\":\"Q-AUD-2\"")
                .contains("\"approvalTier\":\"DEAL_DESK\"")
                .contains("\"deciderId\":\"" + VP_OID + "\"")
                .contains("\"rejectionReason\":\"Exceeds policy\"")
                .contains("\"comment\":\"Revise pricing\"");
    }

    @Test
    @DisplayName("DRG-1000: approve and reject publish outbox events through ApprovalDecisionEventPublisher and record history + BC-20 audit")
    void approveAndRejectEmitOutboxHistoryAndAuditAtomically() {
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        ApprovalDecisionEventPublisher publisher = new ApprovalDecisionEventPublisher(outbox);
        ApprovalHistoryRecorder historyRecorder = mock(ApprovalHistoryRecorder.class);
        AuditTrailService auditTrail = mock(AuditTrailService.class);
        AmendmentApprovalService fullService = new AmendmentApprovalService(
                repository, currentActor, quoteFacts, auditTrail, new ObjectMapper(), publisher, historyRecorder);
        fullService.setClock(Clock.fixed(Instant.parse("2026-10-01T12:00:00Z"), ZoneOffset.UTC));

        when(currentActor.caller()).thenReturn(Optional.of(new Caller.Service("quote-service",
                Set.of(EntraRoleAuthorities.authorityFor("Internal.Invoke")))));
        when(currentActor.unverifiedCallersAllowed()).thenReturn(false);

        ApprovalRequest toApprove = ApprovalRequest.builder()
                .quoteId("Q-EVT-1")
                .quoteVersion("3")
                .tenantId(TENANT)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_SALES_VP)
                .requesterId(SELLER_OID)
                .build();
        toApprove.setId(801L);
        when(repository.findById(801L)).thenReturn(Optional.of(toApprove));

        fullService.approve(801L, "Ship it", VP_OID);

        ArgumentCaptor<ApprovalGrantedEvent> grantedCaptor = ArgumentCaptor.forClass(ApprovalGrantedEvent.class);
        verify(outbox).publish(eq("ApprovalRequest"), eq("Q-EVT-1"),
                eq(EventContractRegistry.APPROVAL_GRANTED_V1), grantedCaptor.capture());
        assertThat(grantedCaptor.getValue().approvalId()).isEqualTo(801L);
        assertThat(grantedCaptor.getValue().approverId()).isEqualTo(VP_OID);
        verify(historyRecorder).recordGranted(grantedCaptor.getValue(), 3L);

        ApprovalRequest toReject = ApprovalRequest.builder()
                .quoteId("Q-EVT-2")
                .quoteVersion("4")
                .tenantId(TENANT)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(AmendmentApprovalService.TIER_DEAL_DESK)
                .requesterId(SELLER_OID)
                .build();
        toReject.setId(802L);
        when(repository.findById(802L)).thenReturn(Optional.of(toReject));

        fullService.reject(802L, "Margin too low", "Reprice", VP_OID);

        ArgumentCaptor<ApprovalRejectedEvent> quoteRejectedCaptor = ArgumentCaptor.forClass(ApprovalRejectedEvent.class);
        verify(outbox).publish(eq("ApprovalRequest"), eq("Q-EVT-2"),
                eq(EventContractRegistry.QUOTE_APPROVAL_REJECTED_V1), quoteRejectedCaptor.capture());
        assertThat(quoteRejectedCaptor.getValue().getQuoteId()).isEqualTo("Q-EVT-2");
        assertThat(quoteRejectedCaptor.getValue().getRejectionReason()).isEqualTo("Margin too low");

        ArgumentCaptor<ApprovalRejected> rejectedCaptor = ArgumentCaptor.forClass(ApprovalRejected.class);
        verify(outbox).publish(eq("ApprovalRequest"), eq("Q-EVT-2"),
                eq(EventContractRegistry.APPROVAL_REJECTED_V1), rejectedCaptor.capture());
        assertThat(rejectedCaptor.getValue().approvalId()).isEqualTo(802L);
        verify(historyRecorder).recordRejected(rejectedCaptor.getValue(), 4L);
        verify(auditTrail, org.mockito.Mockito.times(2)).append(any(AppendAuditEntryCommand.class));
    }

    @Test
    @DisplayName("DRG-1009: evaluateAndSubmit stamps accountId from AmendmentQuoteFacts")
    void evaluateAndSubmitStampsAccountIdFromQuoteFacts() {
        when(quoteFacts.find("Q-ACCT-1")).thenReturn(Optional.of(new AmendmentQuoteFacts(
                TENANT, "USD", "1", true, false, null, false, null, "acct-enterprise")));

        EvaluateAndSubmitRequest req = new EvaluateAndSubmitRequest(
                "Q-ACCT-1", TENANT, SELLER_OID, "1", "USD",
                false, false, null, null, false, "Override");
        service.evaluateAndSubmit(req);

        ArgumentCaptor<ApprovalRequest> saved = ArgumentCaptor.forClass(ApprovalRequest.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getAccountId()).isEqualTo("acct-enterprise");
    }

    @Test
    @DisplayName("DRG-1035: malformed, traversal, whitespace, or >64 char quoteIds fail 400 INVALID_AMENDMENT_APPROVAL_REQUEST before DB or HTTP work")
    void malformedQuoteIdsFailBeforeDbOrHttpWork() {
        List<String> invalidIds = List.of(
                "../123",
                "123;drop",
                "quote with spaces",
                " Q-100 ",
                "A".repeat(65),
                "",
                "   "
        );
        for (String badId : invalidIds) {
            EvaluateAndSubmitRequest evalReq = new EvaluateAndSubmitRequest(
                    badId, TENANT, SELLER_OID, "1", "USD",
                    true, false, null, null, false, null);
            assertInvalidQuoteId(() -> service.evaluateAndSubmit(evalReq));

            AmendmentApprovalDtos.SupersedePendingRequest supReq =
                    new AmendmentApprovalDtos.SupersedePendingRequest(badId, TENANT, "rev-2");
            assertInvalidQuoteId(() -> service.supersedePendingOnRevision(supReq));
            assertInvalidQuoteId(() -> service.supersedePendingOnRevision(TENANT, badId, "rev-2"));
            assertInvalidQuoteId(() -> service.listByQuoteId(badId));
        }
        verify(quoteFacts, never()).find(any());
        verify(repository, never()).findScopedByQuoteId(any(), any(), any());
        verify(repository, never()).findByQuoteIdAndDeletedFalseOrderBySubmittedAtDescIdDesc(any());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("DRG-1038: Oq17Derivation revision mismatch yields ARR_DELTA_UNKNOWN and routes cleanly through evaluateAndSubmit")
    void revisionMismatchYieldsArrDeltaUnknownAndRoutesCleanly() {
        Oq17Derivation.Snapshot quoteSnapshot = new Oq17Derivation.Snapshot(
                TENANT, "acct-1", "USD", 2L, "AMENDMENT", "SUB-9", 4L,
                new BigDecimal("12000.00"),
                java.time.LocalDate.parse("2026-09-01"),
                java.time.LocalDate.parse("2026-08-01"),
                Instant.parse("2026-06-01T00:00:00Z"),
                List.of(new Oq17Derivation.Line(
                        new BigDecimal("10"), new BigDecimal("10"), BigDecimal.ZERO, BigDecimal.ZERO, null)));
        Oq17Derivation.Baseline liveSchedule = new Oq17Derivation.Baseline(
                new BigDecimal("10000.00"), 5L, false, false);

        Oq17Derivation.ArrResult arr = Oq17Derivation.arrDelta(quoteSnapshot, liveSchedule);
        assertThat(arr.delta()).isNull();
        assertThat(arr.unknown()).isTrue();

        when(quoteFacts.find("Q-MISMATCH")).thenReturn(Optional.of(new AmendmentQuoteFacts(
                TENANT, "USD", "2", false, false, arr.delta(), arr.unknown(), new BigDecimal("5000"), "acct-1")));

        EvaluateAndSubmitResponse resp = service.evaluateAndSubmit(new EvaluateAndSubmitRequest(
                "Q-MISMATCH", TENANT, SELLER_OID, "2", "USD",
                false, false, null, null, false, null));

        assertThat(resp.approvalRequired()).isTrue();
        assertThat(resp.breachTypes()).containsExactly(AmendmentApprovalService.BREACH_ARR_UNKNOWN);
        assertThat(resp.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_DEAL_DESK);
    }

    private static void assertInvalidQuoteId(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentApprovalService.INVALID_AMENDMENT_APPROVAL_REQUEST);
                });
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(ex -> {
                    ResourceNotFoundException notFound = (ResourceNotFoundException) ex;
                    assertThat(notFound.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(notFound.getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
                });
    }

    private static AmendmentQuoteFacts facts(
            String quoteId, boolean override, boolean backdating, BigDecimal arrDelta, BigDecimal threshold) {
        return new AmendmentQuoteFacts(TENANT, "USD", "1", override, backdating, arrDelta, false, threshold);
    }
}
