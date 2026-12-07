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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-462 / BC-07-05 application service implementing {@code GetRenewalCandidates(window)} and
 * {@code CreateRenewalOpportunity} with BC-09 uplift rules, tenant isolation, and idempotent repeat handling
 * ({@code DEC-006 OD-W03-2} &amp; {@code OD-W03-3}).
 */
@Service
public class RenewalOpportunityService {

    static final Set<AmendmentDocumentStatus> TERMINAL_RENEWAL_DOC_STATUSES = EnumSet.of(
            AmendmentDocumentStatus.WITHDRAWN,
            AmendmentDocumentStatus.VOID,
            AmendmentDocumentStatus.REJECTED,
            AmendmentDocumentStatus.APPLIED);

    private static final String DEFAULT_CURRENCY = "USD";
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final int MIN_DEFAULT_TERM_MONTHS = 12;

    private final ContractHeaderRepository contractHeaderRepository;
    private final ContractLineRepository contractLineRepository;
    private final AmendmentDocumentRepository amendmentDocumentRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionRatePeriodRepository ratePeriodRepository;
    private final RenewalPolicyRecordRepository renewalPolicyRecordRepository;
    private final RenewalOpportunityRepository renewalOpportunityRepository;
    private final RenewalUpliftCalculator upliftCalculator;
    private final RenewalOpportunityEventPort eventPort;
    private final Clock clock;

    @Autowired
    public RenewalOpportunityService(
            ContractHeaderRepository contractHeaderRepository,
            ContractLineRepository contractLineRepository,
            AmendmentDocumentRepository amendmentDocumentRepository,
            SubscriptionRepository subscriptionRepository,
            SubscriptionRatePeriodRepository ratePeriodRepository,
            RenewalPolicyRecordRepository renewalPolicyRecordRepository,
            RenewalOpportunityRepository renewalOpportunityRepository,
            RenewalUpliftCalculator upliftCalculator,
            RenewalOpportunityEventPort eventPort) {
        this(contractHeaderRepository, contractLineRepository, amendmentDocumentRepository,
                subscriptionRepository, ratePeriodRepository, renewalPolicyRecordRepository,
                renewalOpportunityRepository, upliftCalculator, eventPort, Clock.systemUTC());
    }

    RenewalOpportunityService(
            ContractHeaderRepository contractHeaderRepository,
            ContractLineRepository contractLineRepository,
            AmendmentDocumentRepository amendmentDocumentRepository,
            SubscriptionRepository subscriptionRepository,
            SubscriptionRatePeriodRepository ratePeriodRepository,
            RenewalPolicyRecordRepository renewalPolicyRecordRepository,
            RenewalOpportunityRepository renewalOpportunityRepository,
            RenewalUpliftCalculator upliftCalculator,
            RenewalOpportunityEventPort eventPort,
            Clock clock) {
        this.contractHeaderRepository = contractHeaderRepository;
        this.contractLineRepository = contractLineRepository;
        this.amendmentDocumentRepository = amendmentDocumentRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.ratePeriodRepository = ratePeriodRepository;
        this.renewalPolicyRecordRepository = renewalPolicyRecordRepository;
        this.renewalOpportunityRepository = renewalOpportunityRepository;
        this.upliftCalculator = upliftCalculator;
        this.eventPort = eventPort;
        this.clock = clock;
    }

    /**
     * {@code GetRenewalCandidates(window)}: returns tenant-scoped {@code ACTIVE} fixed-term contracts ending
     * within inclusive {@code [windowStart, windowEnd]} that have neither an {@code OPEN} renewal opportunity
     * for {@code (tenantId, contractId, endDate)} nor an open non-terminal {@code RENEWAL} amendment document,
     * enriched with BC-09 uplift preview.
     */
    @Transactional(readOnly = true)
    public List<RenewalCandidateDto> getRenewalCandidates(UUID tenantId, LocalDate windowStart, LocalDate windowEnd) {
        requireTenant(tenantId);
        if (windowStart == null || windowEnd == null || windowEnd.isBefore(windowStart)) {
            throw new BusinessException(
                    "windowStart and windowEnd are required and windowEnd must not precede windowStart",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_RENEWAL_WINDOW");
        }

        List<ContractHeader> contracts = contractHeaderRepository.findRenewalCandidatesInWindow(
                tenantId, ContractStatus.ACTIVE, TermModel.EVERGREEN, windowStart, windowEnd);
        if (contracts.isEmpty()) {
            return List.of();
        }

        List<UUID> contractIds = contracts.stream().map(ContractHeader::getId).toList();
        Set<ContractTermKey> openOpportunityKeys = renewalOpportunityRepository
                .findByTenantIdAndContractIdInAndStatus(tenantId, contractIds, RenewalOpportunityStatus.OPEN)
                .stream()
                .map(row -> new ContractTermKey(row.getContractId(), row.getCurrentEndDate()))
                .collect(Collectors.toSet());

        Instant now = Instant.now(clock);
        Set<UUID> contractsWithOpenRenewalDocs = amendmentDocumentRepository.findContractIdsWithOpenDocuments(
                tenantId, contractIds, DocumentKind.RENEWAL, TERMINAL_RENEWAL_DOC_STATUSES, now);

        List<ContractHeader> eligible = contracts.stream()
                .filter(c -> !openOpportunityKeys.contains(new ContractTermKey(c.getId(), c.getEndDate())))
                .filter(c -> !contractsWithOpenRenewalDocs.contains(c.getId()))
                .toList();
        if (eligible.isEmpty()) {
            return List.of();
        }

        List<UUID> eligibleIds = eligible.stream().map(ContractHeader::getId).toList();
        Map<UUID, List<Subscription>> subscriptionsByContract = subscriptionRepository
                .findByTenantIdAndContractIdInAndStatusAndDeletedFalse(tenantId, eligibleIds, SubscriptionStatus.ACTIVE)
                .stream()
                .filter(s -> s.getContractId() != null)
                .collect(Collectors.groupingBy(Subscription::getContractId));

        return eligible.stream()
                .map(contract -> toCandidate(tenantId, contract,
                        subscriptionsByContract.getOrDefault(contract.getId(), List.of())))
                .toList();
    }

    /**
     * {@code CreateRenewalOpportunity}: idempotently creates (or returns existing {@code OPEN} with
     * {@code created = false}) a BC-07-05 renewal opportunity for a tenant-owned {@code ACTIVE} fixed-term contract,
     * applying BC-09 uplift rules and invoking {@link RenewalOpportunityEventPort#publishCreated} inside the
     * transaction ONLY when newly created.
     */
    @Transactional
    public RenewalOpportunityDto createRenewalOpportunity(
            UUID tenantId,
            String actor,
            UUID contractId,
            CreateRenewalOpportunityRequest request) {
        requireTenant(tenantId);
        if (actor == null || actor.isBlank()) {
            throw new BusinessException("Actor is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (contractId == null) {
            throw new BusinessException("contractId is required", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }

        // Pessimistic write lock on the parent contract row serializes concurrent creations cleanly without
        // aborting the PostgreSQL transaction; partial unique index uq_renewal_opportunities_open backs it up.
        ContractHeader contract = contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Contract not found"));

        if (contract.getStatus() != ContractStatus.ACTIVE) {
            throw new BusinessException(
                    "Only ACTIVE contracts can create a renewal opportunity",
                    HttpStatus.CONFLICT,
                    "CONTRACT_NOT_ACTIVE");
        }
        if (contract.getTermModel() == TermModel.EVERGREEN || contract.getEndDate() == null) {
            throw new BusinessException(
                    "Evergreen contracts without an end date cannot create a renewal opportunity",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "EVERGREEN_CONTRACT_NOT_RENEWABLE");
        }

        Optional<RenewalOpportunity> existingOpen = renewalOpportunityRepository
                .findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                        tenantId, contractId, contract.getEndDate(), RenewalOpportunityStatus.OPEN);
        if (existingOpen.isPresent()) {
            return RenewalOpportunityDto.from(existingOpen.get(), false);
        }

        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        if (amendmentDocumentRepository.existsOpenDocument(
                tenantId, contractId, DocumentKind.RENEWAL, TERMINAL_RENEWAL_DOC_STATUSES, now)) {
            throw new BusinessException(
                    "Contract already has an open renewal amendment document",
                    HttpStatus.CONFLICT,
                    "RENEWAL_ALREADY_OPEN");
        }

        int renewalTermMonths = resolveRenewalTermMonths(contract, request);
        LocalDate currentEndDate = contract.getEndDate();
        LocalDate renewalStartDate = currentEndDate.plusDays(1);
        LocalDate renewalEndDate = renewalStartDate.plusMonths(renewalTermMonths).minusDays(1);

        List<Subscription> activeSubscriptions = subscriptionRepository
                .findByTenantIdAndContractIdAndStatusAndDeletedFalse(tenantId, contractId, SubscriptionStatus.ACTIVE);
        ContractCommercialBaseline baseline = computeCommercialBaseline(activeSubscriptions);
        ResolvedPolicies policies = resolvePolicies(tenantId, contract, renewalStartDate);
        RenewalUpliftDecision uplift = upliftCalculator.calculateForArr(
                baseline.priorArr(), policies.line(), policies.agreement(), policies.account());

        RenewalOpportunity entity = RenewalOpportunity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .contractId(contract.getId())
                .contractNumber(contract.getContractNumber())
                .customerAccountId(contract.getCustomerAccountId())
                .customerExternalId(baseline.customerExternalId())
                .currentEndDate(currentEndDate)
                .renewalStartDate(renewalStartDate)
                .renewalEndDate(renewalEndDate)
                .renewalTermMonths(renewalTermMonths)
                .currencyCode(baseline.currencyCode())
                .priorArr(uplift.priorArr())
                .upliftedArr(uplift.upliftedArr())
                .upliftMode(uplift.upliftMode())
                .upliftPercentPoints(uplift.upliftPercentPoints())
                .upliftBasis(uplift.upliftBasis())
                .upliftPrecedenceLevel(uplift.upliftPrecedenceLevel())
                .capApplied(uplift.capApplied())
                .floorApplied(uplift.floorApplied())
                .renewalPolicyId(uplift.renewalPolicyId())
                .renewalPolicyVersion(uplift.renewalPolicyVersion())
                .status(RenewalOpportunityStatus.OPEN)
                .createdAt(now)
                .createdBy(actor)
                .build();

        RenewalOpportunity saved = renewalOpportunityRepository.saveAndFlush(entity);
        eventPort.publishCreated(RenewalOpportunityCreatedPayload.from(saved));
        return RenewalOpportunityDto.from(saved, true);
    }

    private RenewalCandidateDto toCandidate(UUID tenantId, ContractHeader contract, List<Subscription> activeSubscriptions) {
        LocalDate currentEndDate = contract.getEndDate();
        LocalDate renewalStartDate = currentEndDate.plusDays(1);
        int termMonths = defaultTermMonths(contract.getStartDate(), currentEndDate);
        LocalDate renewalEndDate = renewalStartDate.plusMonths(termMonths).minusDays(1);

        ContractCommercialBaseline baseline = computeCommercialBaseline(activeSubscriptions);
        ResolvedPolicies policies = resolvePolicies(tenantId, contract, renewalStartDate);
        RenewalUpliftDecision uplift = upliftCalculator.calculateForArr(
                baseline.priorArr(), policies.line(), policies.agreement(), policies.account());

        return new RenewalCandidateDto(
                contract.getId(),
                contract.getContractNumber(),
                contract.getCustomerAccountId(),
                baseline.customerExternalId(),
                contract.getStartDate(),
                currentEndDate,
                renewalStartDate,
                renewalEndDate,
                termMonths,
                baseline.currencyCode(),
                uplift.priorArr(),
                uplift.upliftedArr(),
                uplift.upliftMode(),
                uplift.upliftPercentPoints(),
                uplift.upliftBasis(),
                uplift.upliftPrecedenceLevel(),
                uplift.capApplied(),
                uplift.floorApplied(),
                uplift.renewalPolicyId(),
                uplift.renewalPolicyVersion());
    }

    private ResolvedPolicies resolvePolicies(UUID tenantId, ContractHeader contract, LocalDate effectiveOn) {
        RenewalPolicyRecord linePolicy = null;
        List<ContractLine> lines = contractLineRepository.findByTenantIdAndContractId(tenantId, contract.getId())
                .stream()
                .filter(line -> line.getStatus() != ContractLineStatus.TERMINATED
                        && line.getStatus() != ContractLineStatus.SUPERSEDED)
                .sorted(Comparator.comparing(ContractLine::getLineNo, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        for (ContractLine line : lines) {
            Optional<RenewalPolicyRecord> effective = upliftCalculator.selectEffectivePolicy(
                    renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                            tenantId, RenewalPolicyScopeKind.LINE, line.getId()),
                    effectiveOn);
            if (effective.isPresent()) {
                linePolicy = effective.get();
                break;
            }
        }

        RenewalPolicyRecord agreementPolicy = upliftCalculator.selectEffectivePolicy(
                renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                        tenantId, RenewalPolicyScopeKind.AGREEMENT, contract.getId()),
                effectiveOn).orElse(null);

        RenewalPolicyRecord accountPolicy = upliftCalculator.selectEffectivePolicy(
                renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                        tenantId, RenewalPolicyScopeKind.ACCOUNT, contract.getCustomerAccountId()),
                effectiveOn).orElse(null);

        return new ResolvedPolicies(linePolicy, agreementPolicy, accountPolicy);
    }

    /**
     * Computes exit-period {@code ContractedNet} ARR across the contract's active subscriptions per ADR-023 D-05:
     * for each subscription with non-retired {@link SubscriptionRatePeriod} rows, sums the latest (exit) period's
     * {@code annualRunRate} per accepted line; falls back to {@code subscription.arr} (or {@code mrr * 12}) when
     * no rate periods exist.
     */
    private ContractCommercialBaseline computeCommercialBaseline(List<Subscription> activeSubscriptions) {
        if (activeSubscriptions == null || activeSubscriptions.isEmpty()) {
            return new ContractCommercialBaseline(
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), DEFAULT_CURRENCY, null);
        }

        BigDecimal totalPriorArr = BigDecimal.ZERO;
        String currency = null;
        String customerExternalId = null;

        for (Subscription subscription : activeSubscriptions) {
            if (currency == null && subscription.getCurrencyCode() != null && !subscription.getCurrencyCode().isBlank()) {
                currency = subscription.getCurrencyCode().trim().toUpperCase();
            }
            if (customerExternalId == null && subscription.getCustomerId() != null && !subscription.getCustomerId().isBlank()) {
                customerExternalId = subscription.getCustomerId();
            }
            totalPriorArr = totalPriorArr.add(exitPeriodArrFor(subscription));
        }

        return new ContractCommercialBaseline(
                totalPriorArr.setScale(2, RoundingMode.HALF_UP),
                currency != null ? currency : DEFAULT_CURRENCY,
                customerExternalId);
    }

    private BigDecimal exitPeriodArrFor(Subscription subscription) {
        List<SubscriptionRatePeriod> periods = subscription.getId() == null
                ? List.of()
                : ratePeriodRepository
                        .findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(
                                subscription.getId())
                        .stream()
                        .filter(p -> !p.isRetired())
                        .toList();

        if (!periods.isEmpty()) {
            Map<String, SubscriptionRatePeriod> exitByLine = new LinkedHashMap<>();
            for (SubscriptionRatePeriod period : periods) {
                String lineKey = period.getAcceptedLineUuid() == null ? "" : period.getAcceptedLineUuid();
                SubscriptionRatePeriod current = exitByLine.get(lineKey);
                if (current == null || isLaterPeriod(period, current)) {
                    exitByLine.put(lineKey, period);
                }
            }
            BigDecimal sum = BigDecimal.ZERO;
            for (SubscriptionRatePeriod exit : exitByLine.values()) {
                if (exit.getAnnualRunRate() != null) {
                    sum = sum.add(exit.getAnnualRunRate());
                } else if (exit.getNetMonthly() != null) {
                    sum = sum.add(exit.getNetMonthly().multiply(TWELVE));
                }
            }
            return sum;
        }

        if (subscription.getArr() != null) {
            return subscription.getArr();
        }
        if (subscription.getMrr() != null) {
            return subscription.getMrr().multiply(TWELVE);
        }
        return BigDecimal.ZERO;
    }

    private static boolean isLaterPeriod(SubscriptionRatePeriod candidate, SubscriptionRatePeriod existing) {
        LocalDate candEnd = candidate.getEffectiveEndDate() != null ? candidate.getEffectiveEndDate() : candidate.getEndDate();
        LocalDate existEnd = existing.getEffectiveEndDate() != null ? existing.getEffectiveEndDate() : existing.getEndDate();
        if (candEnd != null && existEnd != null) {
            int cmp = candEnd.compareTo(existEnd);
            if (cmp != 0) {
                return cmp > 0;
            }
        }
        int candSeq = candidate.getSequence() == null ? 0 : candidate.getSequence();
        int existSeq = existing.getSequence() == null ? 0 : existing.getSequence();
        return candSeq >= existSeq;
    }

    private static int resolveRenewalTermMonths(ContractHeader contract, CreateRenewalOpportunityRequest request) {
        if (request != null && request.renewalTermMonths() != null) {
            if (request.renewalTermMonths() < 1) {
                throw new BusinessException(
                        "renewalTermMonths must be at least 1",
                        HttpStatus.BAD_REQUEST,
                        "INVALID_RENEWAL_TERM");
            }
            return request.renewalTermMonths();
        }
        return defaultTermMonths(contract.getStartDate(), contract.getEndDate());
    }

    private static int defaultTermMonths(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            return MIN_DEFAULT_TERM_MONTHS;
        }
        long months = ChronoUnit.MONTHS.between(startDate, endDate.plusDays(1));
        return (int) Math.max(MIN_DEFAULT_TERM_MONTHS, months);
    }

    private static void requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is not on the verified token", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
    }

    private record ContractTermKey(UUID contractId, LocalDate endDate) {
    }

    private record ResolvedPolicies(
            RenewalPolicyRecord line,
            RenewalPolicyRecord agreement,
            RenewalPolicyRecord account) {
    }

    private record ContractCommercialBaseline(
            BigDecimal priorArr,
            String currencyCode,
            String customerExternalId) {
    }
}
