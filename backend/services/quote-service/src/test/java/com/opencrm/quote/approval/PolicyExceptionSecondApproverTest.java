package com.opencrm.quote.approval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.client.QuotePolicyEvaluationRequest;
import com.opencrm.quote.client.QuotePolicyVerdictDto;
import com.opencrm.quote.client.RoutingApprovalDto;
import com.opencrm.quote.client.RoutingApprovalSubmitRequest;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteDto;
import com.opencrm.quote.quote.QuoteMapper;
import com.opencrm.quote.quote.QuoteNumberGenerator;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteService;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.RampScheduleTestSupport;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-1011: a recorded policy exception waives a breach on EvaluateQuote (keeping verdict=PASS so submission
 * succeeds), but sets requiresSecondApprover=true so QuoteService.approve cannot bypass tiered approval.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-1011: policy exception cannot replace a second approver")
class PolicyExceptionSecondApproverTest {

    private static final String TENANT = "tenant-a";

    @Mock
    private QuoteRepository quoteRepository;
    @Mock
    private QuoteMapper quoteMapper;
    @Mock
    private QuoteNumberGenerator quoteNumberGenerator;
    @Mock
    private QuoteEventPublisher eventPublisher;
    @Mock
    private QuoteLineItemRepository quoteLineItemRepository;
    @Mock
    private PricingServiceClient pricingServiceClient;
    @Mock
    private ProductServiceClient productServiceClient;
    @Mock
    private OutboxEventPublisher outboxEventPublisher;
    @Mock
    private ApprovalRoutingClient approvalRoutingClient;
    @Mock
    private ApprovalRequestRepository approvalRequestRepository;
    @Mock
    private RampScheduleGuard rampScheduleGuard;
    @Mock
    private QuoteVersionFactsFactory factsFactory;

    private RoutingQuotePolicyEvaluation policyEvaluation;
    private QuoteService quoteService;
    private ApprovalService approvalService;

    @BeforeEach
    void setUp() {
        policyEvaluation = new RoutingQuotePolicyEvaluation(approvalRoutingClient, factsFactory);
        quoteService = new QuoteService(
                quoteRepository,
                quoteMapper,
                quoteNumberGenerator,
                eventPublisher,
                quoteLineItemRepository,
                pricingServiceClient,
                productServiceClient,
                new ObjectMapper(),
                outboxEventPublisher,
                new CurrentActor("service:quote-service", false),
                RampScheduleTestSupport.guard(quoteLineItemRepository));
        quoteService.setPolicyEvaluation(policyEvaluation);
        approvalService = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                approvalRequestRepository,
                quoteRepository,
                approvalRoutingClient,
                true,
                rampScheduleGuard,
                policyEvaluation);

        lenient().when(factsFactory.from(any(Quote.class))).thenReturn(QuotePolicyEvaluationRequest.builder()
                .quoteId("42").quoteVersion(3L).tenantId(TENANT).build());
    }

    @AfterEach
    void clearCaller() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("waived PASS verdict with requiresSecondApprover=true is refused on QuoteService.approve with 409 APPROVAL_REQUIRED")
    void waivedPassCannotBypassTieredApprovalViaQuoteApprove() {
        TestCallers.signInUserInTenant("reviewer-1", TENANT, null, "DealDesk");
        Quote quote = quote(QuoteStatus.IN_REVIEW, TestTokens.oidOf("seller-1"));
        when(approvalRoutingClient.evaluateQuote(any())).thenReturn(waivedPassDto(true));

        assertThatThrownBy(() -> quoteService.approve(42L))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("APPROVAL_REQUIRED");
                    assertThat(ex.getMessage()).isEqualTo(
                            "Quote Q-42 has a policy exception covering a breach that still requires tiered approval by a second person; submit it for approval instead");
                });

        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.IN_REVIEW);
        verify(quoteRepository, never()).save(any());
    }

    @Test
    @DisplayName("defense-in-depth: non-empty waivedBreaches implies requiresSecondApprover=true even if flag is false on wire")
    void nonEmptyWaivedBreachesImpliesRequiresSecondApprover() {
        Quote quote = quote(QuoteStatus.IN_REVIEW, TestTokens.oidOf("seller-1"));
        when(approvalRoutingClient.evaluateQuote(any())).thenReturn(waivedPassDto(false));

        QuotePolicyVerdict verdict = policyEvaluation.evaluate(quote);

        assertThat(verdict.verdict()).isEqualTo("PASS");
        assertThat(verdict.requiresSecondApprover()).isTrue();
        assertThat(verdict.refusesSubmission()).isFalse();
    }

    @Test
    @DisplayName("clean PASS with requiresSecondApprover=false still succeeds through QuoteService.approve for a second reviewer")
    void cleanPassStillSucceedsThroughQuoteApprove() {
        TestCallers.signInUserInTenant("reviewer-1", TENANT, null, "DealDesk");
        Quote quote = quote(QuoteStatus.IN_REVIEW, TestTokens.oidOf("seller-1"));
        when(approvalRoutingClient.evaluateQuote(any())).thenReturn(QuotePolicyVerdictDto.builder()
                .quoteId("42").quoteVersion(3L).verdict("PASS").breaches(List.of())
                .requiresSecondApprover(false).waivedBreaches(List.of()).build());
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quoteMapper.toDto(quote)).thenReturn(QuoteDto.builder().id(42L).status(QuoteStatus.APPROVED).build());

        QuoteDto approved = quoteService.approve(42L);

        assertThat(approved.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    @DisplayName("waived quote still submits via ApprovalService.submitForApproval and approves via a second person in ApprovalService.approveRequest")
    void waivedQuoteSubmitsAndApprovesThroughTieredApprovalPath() {
        Quote quote = quote(QuoteStatus.IN_REVIEW, TestTokens.oidOf("seller-1"));
        quote.setApprovalTier("DEAL_DESK");
        when(quoteRepository.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(approvalRoutingClient.evaluateQuote(any())).thenReturn(waivedPassDto(true));

        RoutingApprovalDto pending = RoutingApprovalDto.builder()
                .id(9001L)
                .quoteId("42")
                .approvalType("PRICING_OVERRIDE")
                .status("PENDING")
                .approvalTier("DEAL_DESK")
                .requesterId(TestTokens.oidOf("seller-1"))
                .submittedAt(Instant.parse("2026-12-09T10:00:00Z"))
                .build();
        when(approvalRoutingClient.submit(any(RoutingApprovalSubmitRequest.class))).thenReturn(pending);
        when(approvalRoutingClient.getById(9001L)).thenReturn(pending);

        ApprovalRequestDto submitted = approvalService.submitForApproval(
                42L, ApprovalSubmitRequest.builder().expectedVersion(3L).build());

        assertThat(submitted.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.PENDING_APPROVAL);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.PENDING);

        RoutingApprovalDto granted = RoutingApprovalDto.builder()
                .id(9001L)
                .quoteId("42")
                .approvalType("PRICING_OVERRIDE")
                .status("APPROVED")
                .approvalTier("DEAL_DESK")
                .requesterId(TestTokens.oidOf("seller-1"))
                .approverId(TestTokens.oidOf("reviewer-2"))
                .approvedAt(Instant.parse("2026-12-09T10:05:00Z"))
                .build();
        when(approvalRoutingClient.approve(9001L, "second person approved", 3L)).thenReturn(granted);
        when(approvalRoutingClient.getByQuoteId(42L)).thenReturn(List.of(granted));

        ApprovalRequestDto approved = approvalService.approveRequest(
                9001L, ApprovalResponseRequest.builder().comments("second person approved").build());

        assertThat(approved.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.getApprover()).isEqualTo(TestTokens.oidOf("reviewer-2"));
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.APPROVED);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    @DisplayName("QuotePolicyVerdictDto wire JSON defaults requiresSecondApprover to false when absent and parses true when present")
    void wireJsonCompatibilityAcrossJackson2And3() throws Exception {
        String legacyJson = "{\"quoteId\":\"42\",\"quoteVersion\":3,\"verdict\":\"PASS\",\"breaches\":[]}";
        String waivedJson = """
                {"quoteId":"42","quoteVersion":3,"verdict":"PASS","breaches":[],\
                "requiresSecondApprover":true,\
                "waivedBreaches":[{"policyId":7,"policyVersion":1,"thresholdType":"DISCOUNT_PERCENT","actual":"32","limit":"25","reasonCode":"DISCOUNT_ABOVE_LIMIT"}]}""";

        ObjectMapper jackson2 = new ObjectMapper();
        QuotePolicyVerdictDto legacy2 = jackson2.readValue(legacyJson, QuotePolicyVerdictDto.class);
        assertThat(legacy2.isRequiresSecondApprover()).isFalse();
        assertThat(legacy2.getWaivedBreaches()).isNull();

        QuotePolicyVerdictDto waived2 = jackson2.readValue(waivedJson, QuotePolicyVerdictDto.class);
        assertThat(waived2.isRequiresSecondApprover()).isTrue();
        assertThat(waived2.getWaivedBreaches()).hasSize(1);
        assertThat(waived2.getWaivedBreaches().getFirst().getReasonCode()).isEqualTo("DISCOUNT_ABOVE_LIMIT");

        var jackson3 = tools.jackson.databind.json.JsonMapper.builder().build();
        QuotePolicyVerdictDto legacy3 = jackson3.readValue(legacyJson, QuotePolicyVerdictDto.class);
        assertThat(legacy3.isRequiresSecondApprover()).isFalse();
        assertThat(legacy3.getWaivedBreaches()).isNull();

        QuotePolicyVerdictDto waived3 = jackson3.readValue(waivedJson, QuotePolicyVerdictDto.class);
        assertThat(waived3.isRequiresSecondApprover()).isTrue();
        assertThat(waived3.getWaivedBreaches()).hasSize(1);
    }

    private Quote quote(QuoteStatus status, String createdBy) {
        Quote quote = Quote.builder()
                .quoteNumber("Q-42")
                .status(status)
                .tenantId(TENANT)
                .customerExternalId("acct-1")
                .build();
        quote.setId(42L);
        quote.setVersion(3L);
        quote.setUuid("quote-uuid-42");
        quote.setCreatedBy(createdBy);
        lenient().when(quoteRepository.findByIdAndTenantIdAndDeletedFalse(42L, TENANT)).thenReturn(Optional.of(quote));
        return quote;
    }

    private static QuotePolicyVerdictDto waivedPassDto(boolean flag) {
        return QuotePolicyVerdictDto.builder()
                .quoteId("42")
                .quoteVersion(3L)
                .verdict("PASS")
                .breaches(List.of())
                .requiresSecondApprover(flag)
                .waivedBreaches(List.of(QuotePolicyVerdictDto.Breach.builder()
                        .policyId(7L)
                        .policyVersion(1)
                        .thresholdType("DISCOUNT_PERCENT")
                        .actual("32")
                        .limit("25")
                        .reasonCode("DISCOUNT_ABOVE_LIMIT")
                        .build()))
                .build();
    }
}
