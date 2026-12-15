package com.opencrm.contract.renewal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.domain.documents.ContractLineStatus;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.DocumentKind;
import com.opencrm.contract.domain.documents.RenewalPolicyRecord;
import com.opencrm.contract.domain.documents.RenewalPolicyScopeKind;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import com.opencrm.contract.repository.documents.RenewalPolicyRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for {@link RenewalOpportunityService} (DRG-462 / BC-07-05). */
@Tag("unit")
class RenewalOpportunityServiceTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID ACCOUNT_1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant NOW = Instant.parse("2026-11-01T12:00:00Z");

    private ContractHeaderRepository contractHeaderRepository;
    private ContractLineRepository contractLineRepository;
    private AmendmentDocumentRepository amendmentDocumentRepository;
    private SubscriptionRepository subscriptionRepository;
    private SubscriptionRatePeriodRepository ratePeriodRepository;
    private RenewalPolicyRecordRepository renewalPolicyRecordRepository;
    private RenewalOpportunityRepository renewalOpportunityRepository;
    private RenewalOpportunityEventPort eventPort;
    private RenewalOpportunityService service;

    @BeforeEach
    void setUp() {
        contractHeaderRepository = mock(ContractHeaderRepository.class);
        contractLineRepository = mock(ContractLineRepository.class);
        amendmentDocumentRepository = mock(AmendmentDocumentRepository.class);
        subscriptionRepository = mock(SubscriptionRepository.class);
        ratePeriodRepository = mock(SubscriptionRatePeriodRepository.class);
        renewalPolicyRecordRepository = mock(RenewalPolicyRecordRepository.class);
        renewalOpportunityRepository = mock(RenewalOpportunityRepository.class);
        eventPort = mock(RenewalOpportunityEventPort.class);

        service = new RenewalOpportunityService(
                contractHeaderRepository,
                contractLineRepository,
                amendmentDocumentRepository,
                subscriptionRepository,
                ratePeriodRepository,
                renewalPolicyRecordRepository,
                renewalOpportunityRepository,
                new RenewalUpliftCalculator(FakePricingResolveHttpServer.client(false)),
                eventPort,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void rejectsInvalidCandidateWindows() {
        LocalDate start = LocalDate.of(2026, 12, 1);
        LocalDate beforeStart = LocalDate.of(2026, 11, 30);

        for (LocalDate[] pair : new LocalDate[][] {{null, start}, {start, null}, {start, beforeStart}}) {
            assertThatThrownBy(() -> service.getRenewalCandidates(TENANT_A, pair[0], pair[1]))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException be = (BusinessException) ex;
                        assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(be.getErrorCode()).isEqualTo("INVALID_RENEWAL_WINDOW");
                    });
        }
    }

    @Test
    void filtersOutContractsWithOpenRenewalOpportunityOrOpenRenewalAmendmentAndUsesExitPeriodArr() throws Exception {
        UUID eligibleId = UUID.randomUUID();
        UUID hasOpenOppId = UUID.randomUUID();
        UUID hasOpenDocId = UUID.randomUUID();

        ContractHeader eligible = contract(eligibleId, "C-ELIG", LocalDate.of(2024, 1, 1), LocalDate.of(2026, 12, 31));
        ContractHeader withOpenOpp = contract(hasOpenOppId, "C-OPP", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        ContractHeader withOpenDoc = contract(hasOpenDocId, "C-DOC", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

        LocalDate windowStart = LocalDate.of(2026, 12, 1);
        LocalDate windowEnd = LocalDate.of(2026, 12, 31);
        when(contractHeaderRepository.findRenewalCandidatesInWindow(
                TENANT_A, ContractStatus.ACTIVE, TermModel.EVERGREEN, windowStart, windowEnd))
                .thenReturn(List.of(eligible, withOpenOpp, withOpenDoc));

        when(renewalOpportunityRepository.findByTenantIdAndContractIdInAndStatus(
                TENANT_A, List.of(eligibleId, hasOpenOppId, hasOpenDocId), RenewalOpportunityStatus.OPEN))
                .thenReturn(List.of(RenewalOpportunity.builder()
                        .id(UUID.randomUUID())
                        .contractId(hasOpenOppId)
                        .currentEndDate(LocalDate.of(2026, 12, 31))
                        .status(RenewalOpportunityStatus.OPEN)
                        .build()));

        when(amendmentDocumentRepository.findContractIdsWithOpenDocuments(
                TENANT_A, List.of(eligibleId, hasOpenOppId, hasOpenDocId), DocumentKind.RENEWAL,
                RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES, NOW))
                .thenReturn(Set.of(hasOpenDocId));

        Subscription sub = subscription(10L, eligibleId, "CUST-EXT-1", "USD", new BigDecimal("24000.00"));
        when(subscriptionRepository.findByTenantIdAndContractIdInAndStatusAndDeletedFalse(
                TENANT_A, List.of(eligibleId), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));

        // 3-year ramp: Year 1 ARR 24,000, Exit Year 3 ARR 30,000 -> ADR-023 D-05 uses exit period 30,000!
        SubscriptionRatePeriod yr1 = SubscriptionRatePeriod.builder()
                .subscriptionId(10L).acceptedLineUuid("line-1").sequence(1)
                .startDate(LocalDate.of(2024, 1, 1)).endDate(LocalDate.of(2024, 12, 31))
                .netUnitPrice(new BigDecimal("200.0000")).quantity(new BigDecimal("10"))
                .billingFrequency("MONTHLY").annualRunRate(new BigDecimal("24000.00")).retired(false).build();
        SubscriptionRatePeriod yr3 = SubscriptionRatePeriod.builder()
                .subscriptionId(10L).acceptedLineUuid("line-1").sequence(3)
                .startDate(LocalDate.of(2026, 1, 1)).endDate(LocalDate.of(2026, 12, 31))
                .netUnitPrice(new BigDecimal("250.0000")).quantity(new BigDecimal("10"))
                .billingFrequency("MONTHLY").annualRunRate(new BigDecimal("30000.00")).retired(false).build();
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(10L))
                .thenReturn(List.of(yr1, yr3));

        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, eligibleId)).thenReturn(List.of());
        UUID policyId = UUID.randomUUID();
        RenewalPolicyRecord agreementPolicy = RenewalPolicyRecord.builder()
                .id(policyId).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.AGREEMENT)
                .scopeRef(eligibleId).policyVersion(2).mode("UPLIFT_PCT")
                .upliftPercentPoints(new BigDecimal("8.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, eligibleId))
                .thenReturn(List.of(agreementPolicy));
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.ACCOUNT, ACCOUNT_1))
                .thenReturn(List.of());

        List<RenewalCandidateDto> candidates = service.getRenewalCandidates(TENANT_A, windowStart, windowEnd);

        assertThat(candidates).hasSize(1);
        RenewalCandidateDto dto = candidates.getFirst();
        assertThat(dto.contractId()).isEqualTo(eligibleId);
        assertThat(dto.customerExternalId()).isEqualTo("CUST-EXT-1");
        assertThat(dto.proposedRenewalStartDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(dto.proposedRenewalEndDate()).isEqualTo(LocalDate.of(2029, 12, 31));
        assertThat(dto.proposedRenewalTermMonths()).isEqualTo(36);
        assertThat(dto.priorArr()).isEqualByComparingTo("30000.00");
        assertThat(dto.upliftedArr()).isEqualByComparingTo("32400.00");
        assertThat(dto.upliftMode()).isEqualTo("UPLIFT_PCT");
        assertThat(dto.upliftPercentPoints()).isEqualByComparingTo("8.0000");
        assertThat(dto.upliftPrecedenceLevel()).isEqualTo("AGREEMENT");
        assertThat(dto.renewalPolicyId()).isEqualTo(policyId);
        assertThat(dto.renewalPolicyVersion()).isEqualTo(2);
    }

    @Test
    void createsRenewalOpportunityAndEmitsCanonicalEventOnceThenReturnsIdempotentOnRepeat() throws Exception {
        UUID contractId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        ContractHeader contract = contract(contractId, "C-462-1", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A))
                .thenReturn(Optional.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2026, 12, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.empty());
        when(amendmentDocumentRepository.existsOpenDocument(
                TENANT_A, contractId, DocumentKind.RENEWAL, RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES, NOW))
                .thenReturn(false);

        Subscription sub = subscription(20L, contractId, "CUST-462", "EUR", new BigDecimal("50000.00"));
        when(subscriptionRepository.findByTenantIdAndContractIdAndStatusAndDeletedFalse(
                TENANT_A, contractId, SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        SubscriptionRatePeriod period20 = SubscriptionRatePeriod.builder()
                .subscriptionId(20L).acceptedLineUuid("line-20").sequence(1)
                .startDate(LocalDate.of(2026, 1, 1)).endDate(LocalDate.of(2026, 12, 31))
                .netUnitPrice(new BigDecimal("500.0000")).quantity(new BigDecimal("100"))
                .billingFrequency("ANNUAL").annualRunRate(new BigDecimal("50000.00")).retired(false).build();
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(20L))
                .thenReturn(List.of(period20));

        ContractLine line = ContractLine.builder()
                .id(lineId).tenantId(TENANT_A).contractId(contractId).lineNo(1)
                .status(ContractLineStatus.ACTIVE).build();
        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, contractId)).thenReturn(List.of(line));
        RenewalPolicyRecord explicitAccountSame = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.ACCOUNT)
                .scopeRef(ACCOUNT_1).policyVersion(1).mode("SAME")
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.LINE, lineId)).thenReturn(List.of());
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, contractId)).thenReturn(List.of());
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.ACCOUNT, ACCOUNT_1)).thenReturn(List.of(explicitAccountSame));
        when(renewalOpportunityRepository.saveAndFlush(any(RenewalOpportunity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RenewalOpportunityDto created = service.createRenewalOpportunity(
                TENANT_A, "actor-1", contractId, new CreateRenewalOpportunityRequest(24));

        assertThat(created.created()).isTrue();
        assertThat(created.status()).isEqualTo(RenewalOpportunityStatus.OPEN);
        assertThat(created.currentEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(created.renewalStartDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(created.renewalEndDate()).isEqualTo(LocalDate.of(2028, 12, 31));
        assertThat(created.renewalTermMonths()).isEqualTo(24);
        assertThat(created.currencyCode()).isEqualTo("EUR");
        assertThat(created.priorArr()).isEqualByComparingTo("50000.00");
        assertThat(created.upliftedArr()).isEqualByComparingTo("50000.00");
        assertThat(created.upliftMode()).isEqualTo("SAME");
        assertThat(created.upliftPercentPoints()).isEqualByComparingTo("0.0000");
        assertThat(created.upliftBasis()).isEqualTo("CONTRACTED_NET");
        assertThat(created.upliftPrecedenceLevel()).isEqualTo("ACCOUNT");

        ArgumentCaptor<RenewalOpportunityCreatedPayload> payloadCaptor =
                ArgumentCaptor.forClass(RenewalOpportunityCreatedPayload.class);
        verify(eventPort, times(1)).publishCreated(payloadCaptor.capture());
        RenewalOpportunityCreatedPayload payload = payloadCaptor.getValue();
        assertThat(payload.renewalOpportunityId()).isEqualTo(created.id().toString());
        assertThat(payload.contractId()).isEqualTo(contractId.toString());
        assertThat(payload.tenantId()).isEqualTo(TENANT_A.toString());
        assertThat(payload.customerAccountId()).isEqualTo(ACCOUNT_1.toString());
        assertThat(payload.customerExternalId()).isEqualTo("CUST-462");
        assertThat(payload.upliftedArr()).isEqualByComparingTo("50000.00");
        assertThat(payload.createdBy()).isEqualTo("actor-1");

        // Repeat call returns existing with created = false and zero duplicate event emission
        RenewalOpportunity persisted = RenewalOpportunity.builder()
                .id(created.id()).tenantId(TENANT_A).contractId(contractId).contractNumber("C-462-1")
                .customerAccountId(ACCOUNT_1).customerExternalId("CUST-462")
                .currentEndDate(LocalDate.of(2026, 12, 31))
                .renewalStartDate(LocalDate.of(2027, 1, 1)).renewalEndDate(LocalDate.of(2028, 12, 31))
                .renewalTermMonths(24).currencyCode("EUR")
                .priorArr(new BigDecimal("50000.00")).upliftedArr(new BigDecimal("50000.00"))
                .upliftMode("SAME").upliftPercentPoints(new BigDecimal("0.0000"))
                .upliftBasis("CONTRACTED_NET").upliftPrecedenceLevel("DEFAULT")
                .status(RenewalOpportunityStatus.OPEN).createdAt(NOW).createdBy("actor-1").build();
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2026, 12, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.of(persisted));

        RenewalOpportunityDto repeat = service.createRenewalOpportunity(TENANT_A, "actor-2", contractId, null);
        assertThat(repeat.created()).isFalse();
        assertThat(repeat.id()).isEqualTo(created.id());
        verify(eventPort, times(1)).publishCreated(any());
    }

    @Test
    void rejectsUnknownNonActiveEvergreenOpenDocAndInvalidTerm() {
        UUID contractId = UUID.randomUUID();
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor", contractId, null))
                .isInstanceOf(ResourceNotFoundException.class);

        ContractHeader expired = contract(contractId, "C-EXP", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31));
        expired.setStatus(ContractStatus.EXPIRED);
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A)).thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor", contractId, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("CONTRACT_NOT_ACTIVE");

        ContractHeader evergreen = ContractHeader.builder()
                .id(contractId).tenantId(TENANT_A).contractNumber("C-EVG").customerAccountId(ACCOUNT_1)
                .termModel(TermModel.EVERGREEN).startDate(LocalDate.of(2025, 1, 1)).endDate(null)
                .status(ContractStatus.ACTIVE).createdBy("test").build();
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A)).thenReturn(Optional.of(evergreen));
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor", contractId, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("EVERGREEN_CONTRACT_NOT_RENEWABLE");

        ContractHeader active = contract(contractId, "C-ACT", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A)).thenReturn(Optional.of(active));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2026, 12, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.empty());
        when(amendmentDocumentRepository.existsOpenDocument(
                TENANT_A, contractId, DocumentKind.RENEWAL, RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES, NOW))
                .thenReturn(true);
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor", contractId, null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("RENEWAL_ALREADY_OPEN");

        when(amendmentDocumentRepository.existsOpenDocument(
                TENANT_A, contractId, DocumentKind.RENEWAL, RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES, NOW))
                .thenReturn(false);
        assertThatThrownBy(() -> service.createRenewalOpportunity(
                TENANT_A, "actor", contractId, new CreateRenewalOpportunityRequest(0)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("INVALID_RENEWAL_TERM");

        verify(eventPort, never()).publishCreated(any());
    }

    @Test
    void appliedPriorTermRenewalAmendmentDocumentIsTerminalAndDoesNotBlockCandidatesOrCreate() throws Exception {
        assertThat(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES)
                .contains(
                        AmendmentDocumentStatus.WITHDRAWN,
                        AmendmentDocumentStatus.VOID,
                        AmendmentDocumentStatus.REJECTED,
                        AmendmentDocumentStatus.APPLIED);

        UUID contractId = UUID.randomUUID();
        ContractHeader contract = contract(contractId, "C-PRIOR-APPLIED", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        LocalDate windowStart = LocalDate.of(2026, 12, 1);
        LocalDate windowEnd = LocalDate.of(2026, 12, 31);

        when(contractHeaderRepository.findRenewalCandidatesInWindow(
                TENANT_A, ContractStatus.ACTIVE, TermModel.EVERGREEN, windowStart, windowEnd))
                .thenReturn(List.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdInAndStatus(
                TENANT_A, List.of(contractId), RenewalOpportunityStatus.OPEN))
                .thenReturn(List.of());
        when(amendmentDocumentRepository.findContractIdsWithOpenDocuments(
                eq(TENANT_A), eq(List.of(contractId)), eq(DocumentKind.RENEWAL),
                eq(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES), eq(NOW)))
                .thenReturn(Set.of());

        Subscription sub = subscription(30L, contractId, "CUST-APP", "USD", new BigDecimal("60000.00"));
        when(subscriptionRepository.findByTenantIdAndContractIdInAndStatusAndDeletedFalse(
                TENANT_A, List.of(contractId), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        when(subscriptionRepository.findByTenantIdAndContractIdAndStatusAndDeletedFalse(
                TENANT_A, contractId, SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        SubscriptionRatePeriod period30 = SubscriptionRatePeriod.builder()
                .subscriptionId(30L).acceptedLineUuid("line-30").sequence(1)
                .startDate(LocalDate.of(2026, 1, 1)).endDate(LocalDate.of(2026, 12, 31))
                .netUnitPrice(new BigDecimal("500.0000")).quantity(new BigDecimal("10"))
                .billingFrequency("MONTHLY").annualRunRate(new BigDecimal("60000.00")).retired(false).build();
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(30L))
                .thenReturn(List.of(period30));
        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, contractId)).thenReturn(List.of());
        RenewalPolicyRecord accountSame = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.ACCOUNT)
                .scopeRef(ACCOUNT_1).policyVersion(1).mode("SAME")
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, contractId)).thenReturn(List.of());
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.ACCOUNT, ACCOUNT_1)).thenReturn(List.of(accountSame));

        List<RenewalCandidateDto> candidates = service.getRenewalCandidates(TENANT_A, windowStart, windowEnd);
        assertThat(candidates).hasSize(1);
        assertThat(candidates.getFirst().contractId()).isEqualTo(contractId);

        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A))
                .thenReturn(Optional.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2026, 12, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.empty());
        when(amendmentDocumentRepository.existsOpenDocument(
                eq(TENANT_A), eq(contractId), eq(DocumentKind.RENEWAL),
                eq(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES), eq(NOW)))
                .thenReturn(false);
        when(renewalOpportunityRepository.saveAndFlush(any(RenewalOpportunity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RenewalOpportunityDto created = service.createRenewalOpportunity(TENANT_A, "actor-applied", contractId, null);
        assertThat(created.created()).isTrue();
        assertThat(created.contractId()).isEqualTo(contractId);
        verify(eventPort, times(1)).publishCreated(any());
    }

    @Test
    void resolvesPerLineUpliftSeparatelyAndAggregatesWithoutCrossLineOverride() throws Exception {
        UUID contractId = UUID.randomUUID();
        UUID line1Id = UUID.randomUUID();
        UUID line2Id = UUID.randomUUID();
        ContractHeader contract = contract(contractId, "C-MULTI-LINE", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        LocalDate windowStart = LocalDate.of(2026, 12, 1);
        LocalDate windowEnd = LocalDate.of(2026, 12, 31);

        when(contractHeaderRepository.findRenewalCandidatesInWindow(
                TENANT_A, ContractStatus.ACTIVE, TermModel.EVERGREEN, windowStart, windowEnd))
                .thenReturn(List.of(contract));
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A))
                .thenReturn(Optional.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdInAndStatus(
                TENANT_A, List.of(contractId), RenewalOpportunityStatus.OPEN))
                .thenReturn(List.of());
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2026, 12, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.empty());
        when(amendmentDocumentRepository.findContractIdsWithOpenDocuments(
                eq(TENANT_A), eq(List.of(contractId)), eq(DocumentKind.RENEWAL),
                eq(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES), eq(NOW)))
                .thenReturn(Set.of());
        when(amendmentDocumentRepository.existsOpenDocument(
                eq(TENANT_A), eq(contractId), eq(DocumentKind.RENEWAL),
                eq(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES), eq(NOW)))
                .thenReturn(false);

        ContractLine line1 = ContractLine.builder()
                .id(line1Id).tenantId(TENANT_A).contractId(contractId).lineNo(1)
                .acceptedLineUuid("acc-line-1").status(ContractLineStatus.ACTIVE).build();
        ContractLine line2 = ContractLine.builder()
                .id(line2Id).tenantId(TENANT_A).contractId(contractId).lineNo(2)
                .acceptedLineUuid("acc-line-2").status(ContractLineStatus.ACTIVE).build();
        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, contractId))
                .thenReturn(List.of(line1, line2));

        Subscription sub = subscription(40L, contractId, "CUST-ML", "USD", new BigDecimal("200.00"));
        when(subscriptionRepository.findByTenantIdAndContractIdInAndStatusAndDeletedFalse(
                TENANT_A, List.of(contractId), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        when(subscriptionRepository.findByTenantIdAndContractIdAndStatusAndDeletedFalse(
                TENANT_A, contractId, SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));

        SubscriptionRatePeriod p1 = SubscriptionRatePeriod.builder()
                .subscriptionId(40L).acceptedLineUuid("acc-line-1").sequence(1)
                .startDate(LocalDate.of(2026, 1, 1)).endDate(LocalDate.of(2026, 12, 31))
                .netUnitPrice(new BigDecimal("100.0000")).quantity(BigDecimal.ONE)
                .billingFrequency("ANNUAL").annualRunRate(new BigDecimal("100.00")).retired(false).build();
        SubscriptionRatePeriod p2 = SubscriptionRatePeriod.builder()
                .subscriptionId(40L).acceptedLineUuid("acc-line-2").sequence(1)
                .startDate(LocalDate.of(2026, 1, 1)).endDate(LocalDate.of(2026, 12, 31))
                .netUnitPrice(new BigDecimal("100.0000")).quantity(BigDecimal.ONE)
                .billingFrequency("ANNUAL").annualRunRate(new BigDecimal("100.00")).retired(false).build();
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(40L))
                .thenReturn(List.of(p1, p2));

        // Scenario A: Line 1 = 100 @ 10% (110), Line 2 = 100 @ 20% (120) => aggregate 230.00 (NOT 220.00)
        RenewalPolicyRecord line1Policy = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.LINE)
                .scopeRef(line1Id).policyVersion(1).mode("UPLIFT_PCT")
                .upliftPercentPoints(new BigDecimal("10.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        RenewalPolicyRecord line2Policy = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.LINE)
                .scopeRef(line2Id).policyVersion(1).mode("UPLIFT_PCT")
                .upliftPercentPoints(new BigDecimal("20.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.LINE, line1Id)).thenReturn(List.of(line1Policy));
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.LINE, line2Id)).thenReturn(List.of(line2Policy));
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, contractId)).thenReturn(List.of());
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.ACCOUNT, ACCOUNT_1)).thenReturn(List.of());
        when(renewalOpportunityRepository.saveAndFlush(any(RenewalOpportunity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RenewalCandidateDto candA = service.getRenewalCandidates(TENANT_A, windowStart, windowEnd).getFirst();
        assertThat(candA.priorArr()).isEqualByComparingTo("200.00");
        assertThat(candA.upliftedArr()).isEqualByComparingTo("230.00");

        RenewalOpportunityDto createdA = service.createRenewalOpportunity(TENANT_A, "actor-ml", contractId, null);
        assertThat(createdA.priorArr()).isEqualByComparingTo("200.00");
        assertThat(createdA.upliftedArr()).isEqualByComparingTo("230.00");

        // Scenario B: Line 1 has 10% LINE policy, Line 2 has NO line policy, contract has 5% AGREEMENT policy
        // -> Line 1 = 110.00, Line 2 = 105.00 => total 215.00 (Line 1 policy must NOT override agreement on Line 2!)
        RenewalPolicyRecord agreementPolicy = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.AGREEMENT)
                .scopeRef(contractId).policyVersion(1).mode("UPLIFT_PCT")
                .upliftPercentPoints(new BigDecimal("5.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.LINE, line2Id)).thenReturn(List.of());
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, contractId)).thenReturn(List.of(agreementPolicy));

        RenewalCandidateDto candB = service.getRenewalCandidates(TENANT_A, windowStart, windowEnd).getFirst();
        assertThat(candB.priorArr()).isEqualByComparingTo("200.00");
        assertThat(candB.upliftedArr()).isEqualByComparingTo("215.00");

        RenewalOpportunityDto createdB = service.createRenewalOpportunity(TENANT_A, "actor-ml", contractId, null);
        assertThat(createdB.priorArr()).isEqualByComparingTo("200.00");
        assertThat(createdB.upliftedArr()).isEqualByComparingTo("215.00");
    }

    @Test
    void appliesPerFieldPrecedenceLineUpliftAgreementCapOverAccountSameAndNeverDoubleUpliftsOnRepeat() throws Exception {
        UUID contractId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        ContractHeader contract = contract(contractId, "C-DRG-1033", LocalDate.of(2026, 4, 1), LocalDate.of(2027, 3, 31));
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A))
                .thenReturn(Optional.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2027, 3, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.empty());
        when(amendmentDocumentRepository.existsOpenDocument(
                TENANT_A, contractId, DocumentKind.RENEWAL, RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES, NOW))
                .thenReturn(false);

        Subscription sub = subscription(77L, contractId, "CUST-1033", "USD", new BigDecimal("100.00"));
        when(subscriptionRepository.findByTenantIdAndContractIdAndStatusAndDeletedFalse(
                TENANT_A, contractId, SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        SubscriptionRatePeriod period77 = SubscriptionRatePeriod.builder()
                .subscriptionId(77L).acceptedLineUuid("line-77").sequence(1)
                .startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .netUnitPrice(new BigDecimal("100.0000")).quantity(BigDecimal.ONE)
                .billingFrequency("ANNUAL").annualRunRate(new BigDecimal("100.00")).retired(false).build();
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(77L))
                .thenReturn(List.of(period77));

        ContractLine line = ContractLine.builder()
                .id(lineId).tenantId(TENANT_A).contractId(contractId).lineNo(1)
                .status(ContractLineStatus.ACTIVE).build();
        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, contractId)).thenReturn(List.of(line));

        RenewalPolicyRecord lineUplift = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.LINE).scopeRef(lineId)
                .policyVersion(1).mode("UPLIFT_PCT").upliftPercentPoints(new BigDecimal("7.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        RenewalPolicyRecord agreementCap = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.AGREEMENT).scopeRef(contractId)
                .policyVersion(1).maxIncreasePct(new BigDecimal("5.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        RenewalPolicyRecord accountSame = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.ACCOUNT).scopeRef(ACCOUNT_1)
                .policyVersion(1).mode("SAME")
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();

        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.LINE, lineId)).thenReturn(List.of(lineUplift));
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, contractId)).thenReturn(List.of(agreementCap));
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.ACCOUNT, ACCOUNT_1)).thenReturn(List.of(accountSame));
        when(renewalOpportunityRepository.saveAndFlush(any(RenewalOpportunity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RenewalOpportunityDto first = service.createRenewalOpportunity(TENANT_A, "actor-1033", contractId, null);
        assertThat(first.created()).isTrue();
        assertThat(first.renewalStartDate()).isEqualTo(LocalDate.of(2027, 4, 1));
        assertThat(first.priorArr()).isEqualByComparingTo("100.00");
        assertThat(first.upliftedArr()).isEqualByComparingTo("105.00");
        assertThat(first.capApplied()).isTrue();
        assertThat(first.upliftMode()).isEqualTo("UPLIFT_PCT");
        assertThat(first.upliftPrecedenceLevel()).isEqualTo("LINE");

        RenewalOpportunity saved = RenewalOpportunity.builder()
                .id(first.id()).tenantId(TENANT_A).contractId(contractId).contractNumber("C-DRG-1033")
                .customerAccountId(ACCOUNT_1).customerExternalId("CUST-1033")
                .currentEndDate(LocalDate.of(2027, 3, 31))
                .renewalStartDate(LocalDate.of(2027, 4, 1)).renewalEndDate(LocalDate.of(2028, 3, 31))
                .renewalTermMonths(12).currencyCode("USD")
                .priorArr(new BigDecimal("100.00")).upliftedArr(new BigDecimal("105.00"))
                .upliftMode("UPLIFT_PCT").upliftPercentPoints(new BigDecimal("7.0000"))
                .upliftBasis("CONTRACTED_NET").upliftPrecedenceLevel("LINE").capApplied(true)
                .status(RenewalOpportunityStatus.OPEN).createdAt(NOW).createdBy("actor-1033").build();
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2027, 3, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.of(saved));

        RenewalOpportunityDto repeat = service.createRenewalOpportunity(TENANT_A, "actor-1033", contractId, null);
        assertThat(repeat.created()).isFalse();
        assertThat(repeat.upliftedArr()).isEqualByComparingTo("105.00");
        verify(eventPort, times(1)).publishCreated(any());
    }

    @Test
    void failsClosedWhenRenewalPolicyOrExitRateEvidenceIsMissing() throws Exception {
        UUID contractId = UUID.randomUUID();
        ContractHeader contract = contract(contractId, "C-MISSING", LocalDate.of(2026, 4, 1), LocalDate.of(2027, 3, 31));
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A))
                .thenReturn(Optional.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2027, 3, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.empty());
        when(amendmentDocumentRepository.existsOpenDocument(
                TENANT_A, contractId, DocumentKind.RENEWAL, RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES, NOW))
                .thenReturn(false);

        Subscription sub = subscription(88L, contractId, "CUST-MISS", "USD", new BigDecimal("1000.00"));
        when(subscriptionRepository.findByTenantIdAndContractIdAndStatusAndDeletedFalse(
                TENANT_A, contractId, SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, contractId)).thenReturn(List.of());
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                eq(TENANT_A), any(), any())).thenReturn(List.of());

        // 1. Missing exit rate period -> 422 UNRESOLVED_BASIS (never fabricates ARR as unit price!)
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(88L))
                .thenReturn(List.of());
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor", contractId, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });

        // 2. Real exit rate period present, but NO policy on any rung -> 422 UNRESOLVED_RENEWAL_MODE (never defaults to SAME!)
        SubscriptionRatePeriod period88 = SubscriptionRatePeriod.builder()
                .subscriptionId(88L).acceptedLineUuid("line-88").sequence(1)
                .startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .netUnitPrice(new BigDecimal("100.0000")).quantity(new BigDecimal("10"))
                .billingFrequency("ANNUAL").annualRunRate(new BigDecimal("1000.00")).retired(false).build();
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(88L))
                .thenReturn(List.of(period88));
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor", contractId, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                });
        verify(eventPort, never()).publishCreated(any());
    }

    private static ContractHeader contract(UUID id, String number, LocalDate start, LocalDate end) {
        return ContractHeader.builder()
                .id(id)
                .tenantId(TENANT_A)
                .contractNumber(number)
                .customerAccountId(ACCOUNT_1)
                .termModel(TermModel.TERMED)
                .startDate(start)
                .endDate(end)
                .status(ContractStatus.ACTIVE)
                .createdBy("test")
                .build();
    }

    private static Subscription subscription(Long id, UUID contractId, String customerId, String currency, BigDecimal arr)
            throws Exception {
        Subscription sub = Subscription.builder()
                .subscriptionNumber("SUB-" + id)
                .tenantId(TENANT_A)
                .customerId(customerId)
                .customerAccountId(ACCOUNT_1)
                .quoteId("Q-" + id)
                .status(SubscriptionStatus.ACTIVE)
                .planName("Enterprise")
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .arr(arr)
                .currencyCode(currency)
                .build();
        sub.setId(id);
        Field contractIdField = Subscription.class.getDeclaredField("contractId");
        contractIdField.setAccessible(true);
        contractIdField.set(sub, contractId);
        return sub;
    }
}
