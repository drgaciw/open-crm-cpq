package com.opencrm.approval.amendment;

import com.opencrm.approval.amendment.AmendmentApprovalDtos.AmendmentApprovalView;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-560 AmendmentApprovalService unit tests")
class AmendmentApprovalServiceTest {

    private static final String TENANT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String SELLER_OID = "oid-seller-1";
    private static final String VP_OID = "oid-vp-2";

    private ApprovalRequestRepository repository;
    private CurrentActor currentActor;
    private AmendmentApprovalService service;
    private AtomicLong idSeq;

    @BeforeEach
    void setUp() {
        repository = mock(ApprovalRequestRepository.class);
        currentActor = mock(CurrentActor.class);
        idSeq = new AtomicLong(100L);
        service = new AmendmentApprovalService(repository, currentActor);
        service.setClock(Clock.fixed(Instant.parse("2026-10-01T12:00:00Z"), ZoneOffset.UTC));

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
    }

    @Test
    @DisplayName("creates ZERO rows and returns approvalRef=null when no OQ17 trigger fires")
    void noTriggerWritesZeroRows() {
        EvaluateAndSubmitRequest req = new EvaluateAndSubmitRequest(
                "Q-100", TENANT, SELLER_OID, "1", "USD",
                false, false, new BigDecimal("5000"), new BigDecimal("10000"), false, null);

        EvaluateAndSubmitResponse resp = service.evaluateAndSubmit(req);
        assertThat(resp.approvalRequired()).isFalse();
        assertThat(resp.approvalRef()).isNull();
        assertThat(resp.approvalId()).isNull();
        assertThat(resp.breachTypes()).isEmpty();
        verify(repository, never()).saveAndFlush(any());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("routes OVERRIDE -> SALES_VP, BACKDATING/ARR_DELTA -> DEAL_DESK, and fails closed 422 FINANCE_THRESHOLD_REQUIRED")
    void oq17TriggerMatrixAndFinanceThresholdRequired() {
        // Missing financeThresholdAmount when arrDelta supplied -> 422 FINANCE_THRESHOLD_REQUIRED
        EvaluateAndSubmitRequest missingThreshold = new EvaluateAndSubmitRequest(
                "Q-101", TENANT, SELLER_OID, "1", "USD",
                false, false, new BigDecimal("25000"), null, true, null);
        assertThatThrownBy(() -> service.evaluateAndSubmit(missingThreshold))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentApprovalService.FINANCE_THRESHOLD_REQUIRED);
                });

        // BACKDATING + ARR_DELTA_ABOVE_THRESHOLD -> DEAL_DESK
        EvaluateAndSubmitRequest dealDeskReq = new EvaluateAndSubmitRequest(
                "Q-102", TENANT, SELLER_OID, "2", "USD",
                false, true, new BigDecimal("-30000"), new BigDecimal("25000"), true, "Backdated change");
        EvaluateAndSubmitResponse dealDeskResp = service.evaluateAndSubmit(dealDeskReq);
        assertThat(dealDeskResp.approvalRequired()).isTrue();
        assertThat(dealDeskResp.approvalTier()).isEqualTo(AmendmentApprovalService.TIER_DEAL_DESK);
        assertThat(dealDeskResp.approvalRef()).isEqualTo("APR-101");
        assertThat(dealDeskResp.breachTypes()).containsExactly("BACKDATING", "ARR_DELTA_ABOVE_THRESHOLD");

        // OVERRIDE + BACKDATING -> highest tier SALES_VP governs
        EvaluateAndSubmitRequest overrideReq = new EvaluateAndSubmitRequest(
                "Q-103", TENANT, SELLER_OID, "3", "USD",
                true, true, null, null, false, "Override + backdating");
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
}
