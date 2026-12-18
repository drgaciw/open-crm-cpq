package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalMatrix;
import com.opencrm.approval.domain.ApprovalMatrixRule;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.MatrixStatus;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.domain.ThresholdType;
import com.opencrm.approval.dto.ApprovalMatrixDto;
import com.opencrm.approval.dto.ApprovalRequestDto;
import com.opencrm.approval.dto.DefineApprovalMatrixRequest;
import com.opencrm.approval.dto.MatrixRuleRequest;
import com.opencrm.approval.dto.PolicyBreachRequest;
import com.opencrm.approval.dto.SubmitForApprovalRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapper;
import com.opencrm.approval.repository.ApprovalMatrixRepository;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ApprovalRequestedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Approval matrix define, submit, and inbox")
class ApprovalMatrixServiceTest {

    @Mock
    private ApprovalMatrixRepository matrices;
    @Mock
    private ApprovalRequestRepository requests;
    @Mock
    private ApprovalRequestMapper mapper;
    @Mock
    private OutboxEventPublisher outbox;

    private ApprovalMatrixService service;
    private final AtomicLong ids = new AtomicLong(100);

    @BeforeEach
    void setUp() {
        service = new ApprovalMatrixService(matrices, requests, mapper, outbox,
                new CurrentActor("service:approval-routing", false));
        lenient().when(mapper.toDtoList(any())).thenAnswer(invocation -> {
            List<ApprovalRequest> rows = invocation.getArgument(0);
            return rows.stream().map(row -> ApprovalRequestDto.builder()
                    .id(row.getId())
                    .quoteId(row.getQuoteId())
                    .status(row.getStatus())
                    .approvalTier(row.getApprovalTier())
                    .matrixVersion(row.getMatrixVersion())
                    .routingStep(row.getRoutingStep())
                    .stepMode(row.getStepMode())
                    .tenantId(row.getTenantId())
                    .build()).toList();
        });
        lenient().when(requests.save(any(ApprovalRequest.class))).thenAnswer(invocation -> {
            ApprovalRequest row = invocation.getArgument(0);
            if (row.getId() == null) {
                row.setId(ids.incrementAndGet());
            }
            return row;
        });
    }

    @AfterEach
    void signOut() {
        MatrixSessions.clear();
    }

    @Test
    @DisplayName("a revision becomes the next version and deprecates the predecessor")
    void revisionIncrementsTheVersion() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        ApprovalMatrix first = matrix(1L, 1);
        when(matrices.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(first));
        when(matrices.save(any(ApprovalMatrix.class))).thenAnswer(invocation -> {
            ApprovalMatrix saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(2L);
            }
            return saved;
        });

        var defined = service.define(DefineApprovalMatrixRequest.builder()
                .name("Discount route")
                .supersedesMatrixId(1L)
                .rules(List.of(rule(ThresholdType.DISCOUNT_PERCENT, 1, MatrixStepMode.SERIAL, QuoteApprovalTier.CFO)))
                .build());

        assertThat(defined.getMatrixVersion()).isEqualTo(2);
        assertThat(defined.getSupersedesMatrixId()).isEqualTo(1L);
        assertThat(first.getStatus()).isEqualTo(MatrixStatus.DEPRECATED);
        assertThat(defined.getTenantId()).isEqualTo(MatrixSessions.TENANT_A);
    }

    @Test
    @DisplayName("maps a breach type and deal-amount band to approver roles")
    void defineApprovalMatrix_mapsBreachTypeAndAmountToApproverRoles() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        when(matrices.save(any(ApprovalMatrix.class))).thenAnswer(invocation -> {
            ApprovalMatrix saved = invocation.getArgument(0);
            saved.setId(1L);
            return saved;
        });

        ApprovalMatrixDto defined = service.define(DefineApprovalMatrixRequest.builder()
                .name("discount-by-amount")
                .rules(List.of(
                        band(ThresholdType.DISCOUNT_PERCENT, "0", "10000", 1, MatrixStepMode.SERIAL, QuoteApprovalTier.DEAL_DESK),
                        band(ThresholdType.DISCOUNT_PERCENT, "10000", null, 1, MatrixStepMode.SERIAL, QuoteApprovalTier.CFO)))
                .build());

        verify(matrices).save(any(ApprovalMatrix.class));
        assertThat(defined.getSteps()).extracting(
                        step -> step.getSequence(), step -> step.getMode(), step -> step.getRoles(),
                        step -> step.getMinAmountInclusive(), step -> step.getMaxAmountExclusive())
                .containsExactly(
                        tuple(1, MatrixStepMode.SERIAL, List.of(QuoteApprovalTier.DEAL_DESK),
                                new BigDecimal("0"), new BigDecimal("10000")),
                        tuple(1, MatrixStepMode.SERIAL, List.of(QuoteApprovalTier.CFO),
                                new BigDecimal("10000"), null));
    }

    @Test
    @DisplayName("supports serial steps, in sequence order")
    void defineApprovalMatrix_supportsSerialSteps() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        when(matrices.save(any(ApprovalMatrix.class))).thenAnswer(invocation -> {
            ApprovalMatrix saved = invocation.getArgument(0);
            saved.setId(1L);
            return saved;
        });

        ApprovalMatrixDto defined = service.define(serialCommand());

        verify(matrices).save(any(ApprovalMatrix.class));
        assertThat(defined.getSteps()).extracting(step -> step.getSequence(), step -> step.getMode(), step -> step.getRoles())
                .containsExactly(
                        tuple(1, MatrixStepMode.SERIAL, List.of(QuoteApprovalTier.DEAL_DESK)),
                        tuple(2, MatrixStepMode.SERIAL, List.of(QuoteApprovalTier.SALES_VP)),
                        tuple(3, MatrixStepMode.SERIAL, List.of(QuoteApprovalTier.CFO)));
    }

    @Test
    @DisplayName("supports parallel steps: every role on the step approves it")
    void defineApprovalMatrix_supportsParallelSteps() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        when(matrices.save(any(ApprovalMatrix.class))).thenAnswer(invocation -> {
            ApprovalMatrix saved = invocation.getArgument(0);
            saved.setId(1L);
            return saved;
        });

        ApprovalMatrixDto defined = service.define(DefineApprovalMatrixRequest.builder()
                .name("discount-parallel")
                .rules(List.of(
                        band(ThresholdType.DISCOUNT_PERCENT, null, null, 1, MatrixStepMode.PARALLEL, QuoteApprovalTier.SALES_VP),
                        band(ThresholdType.DISCOUNT_PERCENT, null, null, 1, MatrixStepMode.PARALLEL, QuoteApprovalTier.CFO)))
                .build());

        verify(matrices).save(any(ApprovalMatrix.class));
        assertThat(defined.getSteps()).singleElement().satisfies(step -> {
            assertThat(step.getSequence()).isEqualTo(1);
            assertThat(step.getMode()).isEqualTo(MatrixStepMode.PARALLEL);
            assertThat(step.getRoles()).containsExactly(QuoteApprovalTier.SALES_VP, QuoteApprovalTier.CFO);
        });
    }

    @Test
    @DisplayName("is versioned: a revision is a new version and the prior version stays readable")
    void defineApprovalMatrix_isVersioned() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        java.util.Map<Long, ApprovalMatrix> stored = new java.util.HashMap<>();
        java.util.concurrent.atomic.AtomicLong nextId = new java.util.concurrent.atomic.AtomicLong(1);
        when(matrices.save(any(ApprovalMatrix.class))).thenAnswer(invocation -> {
            ApprovalMatrix saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(nextId.getAndIncrement());
            }
            stored.put(saved.getId(), saved);
            return saved;
        });
        when(matrices.findByIdAndDeletedFalse(any())).thenAnswer(invocation ->
                java.util.Optional.ofNullable(stored.get(invocation.getArgument(0))));

        ApprovalMatrixDto first = service.define(serialCommand());
        ApprovalMatrixDto second = service.define(DefineApprovalMatrixRequest.builder()
                .name("discount-serial")
                .supersedesMatrixId(first.getId())
                .rules(serialCommand().getRules())
                .build());

        assertThat(first.getMatrixVersion()).isEqualTo(1);
        assertThat(first.getSupersedesMatrixId()).isNull();
        assertThat(second.getMatrixVersion()).isEqualTo(2);
        assertThat(second.getSupersedesMatrixId()).isEqualTo(first.getId());
        ApprovalMatrixDto reread = service.getById(first.getId());
        assertThat(reread.getMatrixVersion()).isEqualTo(first.getMatrixVersion());
        assertThat(reread.getSteps()).extracting(matrixStep -> matrixStep.getSequence(), matrixStep -> matrixStep.getRoles())
                .containsExactlyElementsOf(first.getSteps().stream()
                        .map(step -> tuple(step.getSequence(), step.getRoles()))
                        .toList());
    }

    @Test
    @DisplayName("serial submit leaves the later step WAITING and emits ApprovalRequested")
    void serialSubmitCreatesWaitingStepAndEvent() {
        MatrixSessions.service("quote-service");
        when(requests.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any())).thenReturn(List.of());
        when(matrices.findByTenantIdAndStatusAndDeletedFalse(MatrixSessions.TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(serialMatrix()));

        List<ApprovalRequestDto> created = service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL));

        assertThat(created).extracting(request -> request.getStatus())
                .containsExactly(ApprovalStatus.PENDING, ApprovalStatus.PENDING);
        assertThat(created).extracting(request -> request.getApprovalTier()).containsExactly("DEAL_DESK", "SALES_VP");
        assertThat(created).allMatch(row -> row.getMatrixVersion() == 4);
        ArgumentCaptor<ApprovalRequestedEvent> event = ArgumentCaptor.forClass(ApprovalRequestedEvent.class);
        verify(outbox).publish(any(), any(), org.mockito.ArgumentMatchers.eq(EventContractRegistry.APPROVAL_REQUESTED_V1),
                event.capture());
        assertThat(event.getValue().approvalRequestIds()).containsExactly(101L, 102L);
        assertThat(event.getValue().steps()).extracting(requestedStep -> requestedStep.status())
                .containsExactly("PENDING", "PENDING");
    }

    @Test
    @DisplayName("parallel submit makes every role in the step PENDING")
    void parallelSubmitIsPendingTogether() {
        MatrixSessions.service("quote-service");
        when(requests.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any())).thenReturn(List.of());
        when(matrices.findByTenantIdAndStatusAndDeletedFalse(MatrixSessions.TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(parallelMatrix()));

        List<ApprovalRequestDto> created = service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL));

        assertThat(created).hasSize(2);
        assertThat(created).allMatch(row -> row.getStatus() == ApprovalStatus.PENDING);
        assertThat(created).extracting(request -> request.getStepMode()).containsOnly(MatrixStepMode.PARALLEL);
    }

    @Test
    @DisplayName("Pass writes nothing and Blocked is refused")
    void passAndBlockedDoNotWrite() {
        MatrixSessions.service("quote-service");
        when(matrices.findByTenantIdAndStatusAndDeletedFalse(MatrixSessions.TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(serialMatrix()));
        assertThat(service.submitForApproval(submission(PolicyVerdict.PASS))).isEmpty();
        assertThatThrownBy(() -> service.submitForApproval(submission(PolicyVerdict.BLOCKED)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo("POLICY_BLOCKED");
        verify(requests, never()).save(any());
        verify(outbox, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("another tenant's quote is 404; a person, or a service actor as acting user, is refused (DRG-980)")
    void crossTenantAndCallerNegatives() {
        MatrixSessions.service("quote-service");
        SubmitForApprovalRequest otherTenant = submission(PolicyVerdict.REQUIRES_APPROVAL);
        otherTenant.setQuoteTenantId(MatrixSessions.TENANT_B);
        assertThatThrownBy(() -> service.submitForApproval(otherTenant))
                .isInstanceOf(ResourceNotFoundException.class);

        SubmitForApprovalRequest serviceActor = submission(PolicyVerdict.REQUIRES_APPROVAL);
        serviceActor.setActingUserId("service:quote-service");
        assertThatThrownBy(() -> service.submitForApproval(serviceActor))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo("INVALID_ACTING_USER");

        MatrixSessions.user("seller", MatrixSessions.TENANT_A, "CPQ.User");
        assertThatThrownBy(() -> service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo("SERVICE_CALLER_REQUIRED");
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("DRG-983 AC-5: more than one active matrix and no named matrix fails closed with 409, a code and a log line")
    void moreThanOneActiveMatrixFailsClosed() {
        MatrixSessions.service("quote-service");
        when(matrices.findByTenantIdAndStatusAndDeletedFalse(MatrixSessions.TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(serialMatrix(), parallelMatrix()));
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(ApprovalMatrixService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatThrownBy(() -> service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL)))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                    .containsExactly(HttpStatus.CONFLICT, "MATRIX_AMBIGUOUS");
            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                assertThat(event.getFormattedMessage()).contains("MATRIX_AMBIGUOUS").contains(MatrixSessions.TENANT_A);
            });
        } finally {
            logger.detachAppender(appender);
        }
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("DRG-983: no active matrix keeps returning 404")
    void noActiveMatrixIsNotFound() {
        MatrixSessions.service("quote-service");
        when(matrices.findByTenantIdAndStatusAndDeletedFalse(MatrixSessions.TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of());
        assertThatThrownBy(() -> service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("the inbox is the caller's tenant and only tiers they may decide")
    void inboxFiltersTenantAndRole() {
        ApprovalRequest dealDesk = pending("DEAL_DESK", MatrixSessions.TENANT_A);
        ApprovalRequest salesVp = pending("SALES_VP", MatrixSessions.TENANT_A);
        ApprovalRequest otherTenant = pending("DEAL_DESK", MatrixSessions.TENANT_B);
        when(requests.findPendingVisibleToTenant(MatrixSessions.TENANT_A)).thenReturn(List.of(dealDesk, salesVp, otherTenant));

        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        assertThat(service.listPendingApprovals(null, null)).extracting(request -> request.getApprovalTier())
                .containsExactly("DEAL_DESK");

        assertThatThrownBy(() -> service.listPendingApprovals("CFO", null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo("APPROVER_ROLE_REQUIRED");
        assertThatThrownBy(() -> service.listPendingApprovals(null, MatrixSessions.TENANT_B))
                .isInstanceOf(ResourceNotFoundException.class);

        MatrixSessions.service("quote-service");
        assertThatThrownBy(() -> service.listPendingApprovals(null, null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo("REQUESTER_MUST_BE_A_USER");
    }

    // H4 (owner decision 2026-11-24): a matrix id that belongs to another tenant answers exactly like a missing id,
    // so the response is not an oracle for which matrix ids exist in other tenants. A tenant parameter that does
    // not match the token is 404: submit quoteTenantId (DRG-980) and inbox ?tenantId (DRG-960).

    @Test
    @DisplayName("reading another tenant's matrix id answers exactly like a missing id")
    void getByIdOfAnotherTenantIsIndistinguishableFromMissing() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        assertNoMatrixOracle(() -> service.getById(9L));
    }

    @Test
    @DisplayName("revising another tenant's matrix answers exactly like a missing predecessor")
    void supersedingAnotherTenantsMatrixIsIndistinguishableFromMissing() {
        MatrixSessions.user("desk", MatrixSessions.TENANT_A, "DealDesk");
        assertNoMatrixOracle(() -> service.define(DefineApprovalMatrixRequest.builder()
                .name("Discount route")
                .supersedesMatrixId(9L)
                .rules(List.of(rule(ThresholdType.DISCOUNT_PERCENT, 1, MatrixStepMode.SERIAL, QuoteApprovalTier.CFO)))
                .build()));
        verify(matrices, never()).save(any());
    }

    @Test
    @DisplayName("a seller submitting with another tenant's matrix id gets the same answer as a missing id")
    void submittingWithAnotherTenantsMatrixIsIndistinguishableFromMissing() {
        MatrixSessions.service("quote-service");
        SubmitForApprovalRequest request = submission(PolicyVerdict.REQUIRES_APPROVAL);
        request.setMatrixId(9L);
        assertNoMatrixOracle(() -> service.submitForApproval(request));
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("DRG-1008: pending CONTRACT_MODIFICATION row on same or different quoteVersion does not stand in or conflict with matrix submit")
    void pendingContractModificationDoesNotStandInOrConflictWithMatrixSubmit() {
        MatrixSessions.service("quote-service");
        when(matrices.findByTenantIdAndStatusAndDeletedFalse(MatrixSessions.TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(serialMatrix()));

        // (a) Pending CONTRACT_MODIFICATION on SAME quoteVersion ("7") must NOT stand in for matrix rows
        ApprovalRequest sameVersionAmendment = ApprovalRequest.builder()
                .quoteId("42")
                .quoteVersion("7")
                .approvalType(com.opencrm.approval.domain.ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier("SALES_VP")
                .tenantId(MatrixSessions.TENANT_A)
                .requesterId("someone-else")
                .build();
        sameVersionAmendment.setId(901L);
        when(requests.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any()))
                .thenReturn(List.of(sameVersionAmendment));

        List<ApprovalRequestDto> sameVersionCreated = service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL));
        assertThat(sameVersionCreated).extracting(approvalRequest -> approvalRequest.getApprovalTier())
                .containsExactly("DEAL_DESK", "SALES_VP");
        assertThat(sameVersionCreated).extracting(approvalRequest -> approvalRequest.getId()).doesNotContain(901L);

        // (b) Pending CONTRACT_MODIFICATION on DIFFERENT quoteVersion ("6") must NOT throw 409 APPROVAL_ALREADY_OPEN
        ApprovalRequest diffVersionAmendment = ApprovalRequest.builder()
                .quoteId("42")
                .quoteVersion("6")
                .approvalType(com.opencrm.approval.domain.ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier("DEAL_DESK")
                .tenantId(MatrixSessions.TENANT_A)
                .requesterId("someone-else")
                .build();
        diffVersionAmendment.setId(902L);
        when(requests.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any()))
                .thenReturn(List.of(diffVersionAmendment));

        List<ApprovalRequestDto> diffVersionCreated = service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL));
        assertThat(diffVersionCreated).extracting(request -> request.getApprovalTier())
                .containsExactly("DEAL_DESK", "SALES_VP");
        assertThat(diffVersionCreated).extracting(request -> request.getId()).doesNotContain(902L);
    }

    @Test
    @DisplayName("DRG-1009: matrix submit stamps quoteAccountId and account-scoped inbox hides cross-account and missing-account rows")
    void submitForApprovalStampsQuoteAccountIdAndInboxScopesByAccount() {
        MatrixSessions.service("quote-service");
        when(requests.findByQuoteIdAndDeletedFalseAndStatusIn(any(), any())).thenReturn(List.of());
        when(matrices.findByTenantIdAndStatusAndDeletedFalse(MatrixSessions.TENANT_A, MatrixStatus.ACTIVE))
                .thenReturn(List.of(serialMatrix()));

        SubmitForApprovalRequest req = submission(PolicyVerdict.REQUIRES_APPROVAL);
        req.setQuoteAccountId("  acct-alpha  ");
        service.submitForApproval(req);

        ArgumentCaptor<ApprovalRequest> savedCaptor = ArgumentCaptor.forClass(ApprovalRequest.class);
        verify(requests, org.mockito.Mockito.times(2)).save(savedCaptor.capture());
        assertThat(savedCaptor.getAllValues()).extracting(approvalRequest -> approvalRequest.getAccountId())
                .containsOnly("acct-alpha");

        ApprovalRequest acctAlpha = pending("DEAL_DESK", MatrixSessions.TENANT_A);
        acctAlpha.setId(11L);
        acctAlpha.setAccountId("acct-alpha");
        ApprovalRequest acctBeta = pending("DEAL_DESK", MatrixSessions.TENANT_A);
        acctBeta.setId(12L);
        acctBeta.setAccountId("acct-beta");
        ApprovalRequest missingAccount = pending("DEAL_DESK", MatrixSessions.TENANT_A);
        missingAccount.setId(13L);
        missingAccount.setAccountId(null);
        when(requests.findPendingVisibleToTenant(MatrixSessions.TENANT_A))
                .thenReturn(List.of(acctAlpha, acctBeta, missingAccount));

        MatrixSessions.userInAccount("desk", MatrixSessions.TENANT_A, "acct-alpha", "DealDesk");
        assertThat(service.listPendingApprovals(null, null))
                .extracting(request -> request.getId())
                .containsExactly(11L);
    }

    @Test
    @DisplayName("DRG-998: authenticated missing-tenant returns 403 TENANT_REQUIRED across define, getById, submit, and inbox; unauthenticated stays 401; role check runs first")
    void missingTenantReturns403WithRoleFirstAndUnauthenticated401() {
        // Unauthenticated stays 401 across define, getById, submit, and inbox
        MatrixSessions.clear();
        assertThatThrownBy(() -> service.define(serialCommand()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        assertThatThrownBy(() -> service.getById(1L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        assertThatThrownBy(() -> service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");

        // Role / caller-type check still runs BEFORE missing-tenant check
        MatrixSessions.user("rep-no-tid", null, "CPQ.User");
        assertThatThrownBy(() -> service.define(serialCommand()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.FORBIDDEN, "MATRIX_ROLE_REQUIRED");
        assertThatThrownBy(() -> service.getById(1L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.FORBIDDEN, "MATRIX_ROLE_REQUIRED");
        assertThatThrownBy(() -> service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.FORBIDDEN, "SERVICE_CALLER_REQUIRED");

        // Authenticated authorized caller with missing tid gets 403 TENANT_REQUIRED (exact inbox parity)
        MatrixSessions.user("desk-no-tid", null, "DealDesk");
        assertThatThrownBy(() -> service.define(serialCommand()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(),
                        ex -> ((BusinessException) ex).getErrorCode(),
                        throwable -> throwable.getMessage())
                .containsExactly(HttpStatus.FORBIDDEN, "TENANT_REQUIRED", "A tenant claim is required");
        assertThatThrownBy(() -> service.getById(1L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(),
                        ex -> ((BusinessException) ex).getErrorCode(),
                        throwable -> throwable.getMessage())
                .containsExactly(HttpStatus.FORBIDDEN, "TENANT_REQUIRED", "A tenant claim is required");
        assertThatThrownBy(() -> service.listPendingApprovals(null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(),
                        ex -> ((BusinessException) ex).getErrorCode(),
                        throwable -> throwable.getMessage())
                .containsExactly(HttpStatus.FORBIDDEN, "TENANT_REQUIRED", "A tenant claim is required");

        MatrixSessions.serviceWithTenant("quote-service", null);
        assertThatThrownBy(() -> service.submitForApproval(submission(PolicyVerdict.REQUIRES_APPROVAL)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(),
                        ex -> ((BusinessException) ex).getErrorCode(),
                        throwable -> throwable.getMessage())
                .containsExactly(HttpStatus.FORBIDDEN, "TENANT_REQUIRED", "A tenant claim is required");
        verify(matrices, never()).save(any());
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("dev mode without a JWT lists pending quote approvals unscoped while a JWT without tid is still 403")
    void devModeInboxWithoutJwtListsUnscopedWhileJwtWithoutTidRemainsForbidden() {
        ApprovalMatrixService devService = new ApprovalMatrixService(
                matrices, requests, mapper, outbox,
                new CurrentActor("service:approval-routing", true));
        ApprovalRequest quoteRow = ApprovalRequest.builder()
                .quoteId("42")
                .approvalType(com.opencrm.approval.domain.ApprovalType.QUOTE)
                .status(ApprovalStatus.PENDING)
                .approvalTier("DEAL_DESK")
                .requesterId("someone-else")
                .build();
        quoteRow.setId(1L);
        ApprovalRequest amendmentRow = ApprovalRequest.builder()
                .quoteId("42")
                .approvalType(com.opencrm.approval.domain.ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier("DEAL_DESK")
                .requesterId("someone-else")
                .build();
        amendmentRow.setId(2L);
        when(requests.findByStatus(ApprovalStatus.PENDING)).thenReturn(List.of(quoteRow, amendmentRow));

        MatrixSessions.clear();
        assertThat(devService.listPendingApprovals(null, null))
                .extracting(request -> request.getId())
                .containsExactly(1L);

        MatrixSessions.user("desk-no-tid", null, "DealDesk");
        assertThatThrownBy(() -> devService.listPendingApprovals(null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(),
                        ex -> ((BusinessException) ex).getErrorCode(),
                        throwable -> throwable.getMessage())
                .containsExactly(HttpStatus.FORBIDDEN, "TENANT_REQUIRED", "A tenant claim is required");
    }

    /** Runs the call with matrix 9 missing, then with matrix 9 owned by tenant B; both must fail identically (404). */
    private void assertNoMatrixOracle(Runnable call) {
        when(matrices.findByIdAndDeletedFalse(9L)).thenReturn(Optional.empty());
        Throwable missing = org.assertj.core.api.Assertions.catchThrowable(call::run);

        ApprovalMatrix otherTenants = matrix(9L, 1);
        otherTenants.setTenantId(MatrixSessions.TENANT_B);
        when(matrices.findByIdAndDeletedFalse(9L)).thenReturn(Optional.of(otherTenants));
        Throwable foreign = org.assertj.core.api.Assertions.catchThrowable(call::run);

        assertThat(missing).isInstanceOf(ResourceNotFoundException.class);
        assertThat(((BusinessException) missing).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreign).isExactlyInstanceOf(missing.getClass()).hasMessage(missing.getMessage());
        assertThat(((BusinessException) foreign).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(((BusinessException) foreign).getErrorCode()).isEqualTo(((BusinessException) missing).getErrorCode());
    }

    private static SubmitForApprovalRequest submission(PolicyVerdict verdict) {
        return SubmitForApprovalRequest.builder()
                .quoteId("42")
                .quoteVersion("7")
                .verdict(verdict)
                .quoteTenantId(MatrixSessions.TENANT_A)
                .actingUserId(com.opencrm.security.test.TestTokens.oidOf("seller"))
                .breaches(List.of(PolicyBreachRequest.builder()
                        .breachType("DISCOUNT_PERCENT")
                        .actual(new BigDecimal("30"))
                        .limit(new BigDecimal("10"))
                        .amount(new BigDecimal("25000"))
                        .build()))
                .build();
    }

    private static ApprovalMatrix serialMatrix() {
        ApprovalMatrix matrix = emptyMatrix(8L, 4);
        matrix.addRule(stored("DISCOUNT_PERCENT", 1, MatrixStepMode.SERIAL, QuoteApprovalTier.DEAL_DESK));
        matrix.addRule(stored("DISCOUNT_PERCENT", 2, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP));
        return matrix;
    }

    private static ApprovalMatrix parallelMatrix() {
        ApprovalMatrix matrix = emptyMatrix(8L, 4);
        matrix.addRule(stored("DISCOUNT_PERCENT", 1, MatrixStepMode.PARALLEL, QuoteApprovalTier.DEAL_DESK));
        matrix.addRule(stored("DISCOUNT_PERCENT", 1, MatrixStepMode.PARALLEL, QuoteApprovalTier.SALES_VP));
        return matrix;
    }

    private static ApprovalMatrix emptyMatrix(Long id, int version) {
        ApprovalMatrix matrix = ApprovalMatrix.builder()
                .name("route")
                .status(MatrixStatus.ACTIVE)
                .matrixVersion(version)
                .tenantId(MatrixSessions.TENANT_A)
                .build();
        matrix.setId(id);
        return matrix;
    }

    private static ApprovalMatrix matrix(Long id, int version) {
        ApprovalMatrix matrix = ApprovalMatrix.builder()
                .name("route")
                .status(MatrixStatus.ACTIVE)
                .matrixVersion(version)
                .tenantId(MatrixSessions.TENANT_A)
                .build();
        matrix.setId(id);
        matrix.addRule(stored("DISCOUNT_PERCENT", 1, MatrixStepMode.SERIAL, QuoteApprovalTier.DEAL_DESK));
        return matrix;
    }

    private static ApprovalMatrixRule stored(String type, int order, MatrixStepMode mode, QuoteApprovalTier role) {
        return ApprovalMatrixRule.builder()
                .breachType(type)
                .amountMin(BigDecimal.ZERO)
                .amountMax(new BigDecimal("100000"))
                .stepOrder(order)
                .stepMode(mode)
                .approverRole(role)
                .build();
    }

    private static DefineApprovalMatrixRequest serialCommand() {
        return DefineApprovalMatrixRequest.builder()
                .name("discount-serial")
                .rules(List.of(
                        band(ThresholdType.DISCOUNT_PERCENT, null, null, 1, MatrixStepMode.SERIAL, QuoteApprovalTier.DEAL_DESK),
                        band(ThresholdType.DISCOUNT_PERCENT, null, null, 2, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP),
                        band(ThresholdType.DISCOUNT_PERCENT, null, null, 3, MatrixStepMode.SERIAL, QuoteApprovalTier.CFO)))
                .build();
    }

    private static MatrixRuleRequest band(ThresholdType type, String min, String max, int order,
                                          MatrixStepMode mode, QuoteApprovalTier role) {
        return MatrixRuleRequest.builder()
                .breachType(type)
                .amountMin(min == null ? null : new BigDecimal(min))
                .amountMax(max == null ? null : new BigDecimal(max))
                .stepOrder(order)
                .stepMode(mode)
                .approverRole(role)
                .build();
    }

    private static MatrixRuleRequest rule(ThresholdType type, int order, MatrixStepMode mode, QuoteApprovalTier role) {
        return MatrixRuleRequest.builder()
                .breachType(type)
                .amountMin(BigDecimal.ZERO)
                .amountMax(new BigDecimal("100000"))
                .stepOrder(order)
                .stepMode(mode)
                .approverRole(role)
                .build();
    }

    private static ApprovalRequest pending(String tier, String tenant) {
        ApprovalRequest row = ApprovalRequest.builder()
                .quoteId("42")
                .approvalType(com.opencrm.approval.domain.ApprovalType.QUOTE)
                .status(ApprovalStatus.PENDING)
                .approvalTier(tier)
                .tenantId(tenant)
                .requesterId("someone-else")
                .build();
        row.setId(tenant.equals(MatrixSessions.TENANT_A) ? ("DEAL_DESK".equals(tier) ? 1L : 2L) : 3L);
        return row;
    }
}
