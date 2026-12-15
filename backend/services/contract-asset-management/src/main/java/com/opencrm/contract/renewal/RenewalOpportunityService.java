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
import org.springframework.beans.factory.ObjectProvider;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
    private static final int MIN_DEFAULT_TERM_MONTHS = 12;
    private static final Set<String> UPLIFT_APPLIED_EXPLANATION_CODES = Set.of(
            "RENEWAL_UPLIFT_APPLIED",
            "RENEWAL_UPLIFT_POLICY");
    private static final Set<String> V1_29_ALLOWED_MODES = Set.of(
            RenewalUpliftCalculator.MODE_SAME,
            RenewalUpliftCalculator.MODE_UPLIFT_PCT);
    private static final Set<String> V1_29_ALLOWED_PRECEDENCE = Set.of(
            RenewalUpliftCalculator.PRECEDENCE_LINE,
            RenewalUpliftCalculator.PRECEDENCE_AGREEMENT,
            RenewalUpliftCalculator.PRECEDENCE_ACCOUNT,
            RenewalUpliftCalculator.PRECEDENCE_DEFAULT);

    private final ContractHeaderRepository contractHeaderRepository;
    private final ContractLineRepository contractLineRepository;
    private final AmendmentDocumentRepository amendmentDocumentRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionRatePeriodRepository ratePeriodRepository;
    private final RenewalPolicyRecordRepository renewalPolicyRecordRepository;
    private final RenewalOpportunityRepository renewalOpportunityRepository;
    private final RenewalUpliftCalculator upliftCalculator;
    private final RenewalOpportunityEventPort eventPort;
    private final RenewalSupplementalRungProvider supplementalRungProvider;
    private final AppliedRenewalLookup appliedRenewalLookup;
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
            RenewalOpportunityEventPort eventPort,
            ObjectProvider<RenewalSupplementalRungProvider> supplementalRungProvider,
            ObjectProvider<AppliedRenewalLookup> appliedRenewalLookup) {
        this(contractHeaderRepository, contractLineRepository, amendmentDocumentRepository,
                subscriptionRepository, ratePeriodRepository, renewalPolicyRecordRepository,
                renewalOpportunityRepository, upliftCalculator, eventPort,
                supplementalRungProvider == null
                        ? RenewalSupplementalRungProvider.EMPTY
                        : supplementalRungProvider.getIfAvailable(() -> RenewalSupplementalRungProvider.EMPTY),
                appliedRenewalLookup == null ? null : appliedRenewalLookup.getIfAvailable(),
                Clock.systemUTC());
    }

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
                renewalOpportunityRepository, upliftCalculator, eventPort,
                RenewalSupplementalRungProvider.EMPTY, null, Clock.systemUTC());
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
        this(contractHeaderRepository, contractLineRepository, amendmentDocumentRepository,
                subscriptionRepository, ratePeriodRepository, renewalPolicyRecordRepository,
                renewalOpportunityRepository, upliftCalculator, eventPort,
                RenewalSupplementalRungProvider.EMPTY, null, clock);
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
            RenewalSupplementalRungProvider supplementalRungProvider,
            Clock clock) {
        this(contractHeaderRepository, contractLineRepository, amendmentDocumentRepository,
                subscriptionRepository, ratePeriodRepository, renewalPolicyRecordRepository,
                renewalOpportunityRepository, upliftCalculator, eventPort,
                supplementalRungProvider, null, clock);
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
            RenewalSupplementalRungProvider supplementalRungProvider,
            AppliedRenewalLookup appliedRenewalLookup,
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
        this.supplementalRungProvider = supplementalRungProvider == null
                ? RenewalSupplementalRungProvider.EMPTY
                : supplementalRungProvider;
        this.appliedRenewalLookup = appliedRenewalLookup;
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

        List<UUID> contractIds = contracts.stream().map(contractHeader -> contractHeader.getId()).toList();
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

        List<UUID> eligibleIds = eligible.stream().map(contractHeader -> contractHeader.getId()).toList();
        Map<UUID, List<Subscription>> subscriptionsByContract = subscriptionRepository
                .findByTenantIdAndContractIdInAndStatusAndDeletedFalse(tenantId, eligibleIds, SubscriptionStatus.ACTIVE)
                .stream()
                .filter(s -> s.getContractId() != null)
                .collect(Collectors.groupingBy(subscription -> subscription.getContractId()));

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
        AggregatedContractUplift aggregated = resolveContractUplift(
                tenantId, contract, renewalStartDate, renewalTermMonths, activeSubscriptions);
        RenewalUpliftDecision uplift = validateForLedgerPersistence(aggregated.decision());

        UUID persistedPolicyId = (uplift.renewalPolicyId() != null
                && uplift.renewalPolicyVersion() != null && uplift.renewalPolicyVersion() >= 1)
                ? uplift.renewalPolicyId()
                : null;
        Integer persistedPolicyVersion = persistedPolicyId != null ? uplift.renewalPolicyVersion() : null;

        RenewalOpportunity entity = RenewalOpportunity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .contractId(contract.getId())
                .contractNumber(contract.getContractNumber())
                .customerAccountId(contract.getCustomerAccountId())
                .customerExternalId(aggregated.customerExternalId())
                .currentEndDate(currentEndDate)
                .renewalStartDate(renewalStartDate)
                .renewalEndDate(renewalEndDate)
                .renewalTermMonths(renewalTermMonths)
                .currencyCode(aggregated.currencyCode())
                .priorArr(uplift.priorArr())
                .upliftedArr(uplift.upliftedArr())
                .upliftMode(uplift.upliftMode())
                .upliftPercentPoints(uplift.upliftPercentPoints())
                .upliftBasis(uplift.upliftBasis())
                .upliftPrecedenceLevel(uplift.upliftPrecedenceLevel())
                .capApplied(uplift.capApplied())
                .floorApplied(uplift.floorApplied())
                .renewalPolicyId(persistedPolicyId)
                .renewalPolicyVersion(persistedPolicyVersion)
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

        AggregatedContractUplift aggregated = resolveContractUplift(
                tenantId, contract, renewalStartDate, termMonths, activeSubscriptions);
        RenewalUpliftDecision uplift = aggregated.decision();

        return new RenewalCandidateDto(
                contract.getId(),
                contract.getContractNumber(),
                contract.getCustomerAccountId(),
                aggregated.customerExternalId(),
                contract.getStartDate(),
                currentEndDate,
                renewalStartDate,
                renewalEndDate,
                termMonths,
                aggregated.currencyCode(),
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

    /**
     * Resolves BC-09 uplift per contract line against each line's commercial baseline and aggregates
     * the resulting amounts (DRG-1018). A line-scoped policy applies strictly to its owning contract line
     * and never overrides the agreement/account policy on unrelated lines.
     */
    private AggregatedContractUplift resolveContractUplift(
            UUID tenantId,
            ContractHeader contract,
            LocalDate effectiveOn,
            int renewalTermMonths,
            List<Subscription> activeSubscriptions) {
        List<ContractLine> activeLines = contractLineRepository.findByTenantIdAndContractId(tenantId, contract.getId())
                .stream()
                .filter(line -> line.getStatus() != ContractLineStatus.TERMINATED
                        && line.getStatus() != ContractLineStatus.SUPERSEDED)
                .sorted(Comparator.comparing((ContractLine contractLine) -> contractLine.getLineNo(), Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        Map<UUID, ContractLine> lineById = new LinkedHashMap<>();
        Map<String, ContractLine> lineByAcceptedUuid = new HashMap<>();
        Map<UUID, RenewalPolicyRecord> linePoliciesById = new HashMap<>();
        for (ContractLine line : activeLines) {
            if (line.getId() != null) {
                lineById.put(line.getId(), line);
                upliftCalculator.selectEffectivePolicy(
                                renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                                        tenantId, RenewalPolicyScopeKind.LINE, line.getId()),
                                effectiveOn)
                        .ifPresent(policy -> linePoliciesById.put(line.getId(), policy));
            }
            if (line.getAcceptedLineUuid() != null && !line.getAcceptedLineUuid().isBlank()) {
                lineByAcceptedUuid.put(line.getAcceptedLineUuid().trim(), line);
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

        String currency = null;
        String customerExternalId = null;
        List<LineCommercialSlice> slices = new ArrayList<>();

        if (activeSubscriptions != null) {
            for (Subscription subscription : activeSubscriptions) {
                if (currency == null && subscription.getCurrencyCode() != null && !subscription.getCurrencyCode().isBlank()) {
                    currency = subscription.getCurrencyCode().trim().toUpperCase();
                }
                if (customerExternalId == null && subscription.getCustomerId() != null && !subscription.getCustomerId().isBlank()) {
                    customerExternalId = subscription.getCustomerId();
                }
                collectSlicesForSubscription(subscription, activeLines, activeSubscriptions.size(),
                        lineById, lineByAcceptedUuid, slices);
            }
        }

        String resolvedCurrency = currency != null ? currency : DEFAULT_CURRENCY;

        boolean contractAlreadyRenewedForDate = hasAppliedRenewalForEffectiveDate(tenantId, contract.getId(), effectiveOn);

        if (slices.isEmpty()) {
            throw new BusinessException(
                    "Contract " + contract.getId() + " has no active exit rate period with unit price and quantity evidence",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }

        if (slices.size() == 1) {
            LineCommercialSlice only = slices.getFirst();
            RenewalPolicyRecord linePolicy = only.contractLineId() == null ? null : linePoliciesById.get(only.contractLineId());
            RenewalUpliftDecision singleDecision = calculateLineUplift(
                    tenantId, contract, only, effectiveOn, resolvedCurrency, renewalTermMonths,
                    linePolicy, agreementPolicy, accountPolicy, contractAlreadyRenewedForDate);
            return new AggregatedContractUplift(singleDecision, resolvedCurrency, customerExternalId);
        }

        BigDecimal totalPriorArr = BigDecimal.ZERO;
        BigDecimal totalUpliftedArr = BigDecimal.ZERO;
        boolean anyCapApplied = false;
        boolean anyFloorApplied = false;
        boolean anyClausePrecedence = false;
        boolean anyLinePrecedence = false;
        boolean anyStartFromScratch = false;
        boolean allSameMode = true;
        String nonContractedBasis = null;
        Set<UUID> distinctPolicyIds = new LinkedHashSet<>();
        RenewalUpliftDecision firstDecision = null;
        boolean allIdenticalPolicyAndParams = true;

        for (LineCommercialSlice slice : slices) {
            RenewalPolicyRecord linePolicy = slice.contractLineId() == null ? null : linePoliciesById.get(slice.contractLineId());
            RenewalUpliftDecision d = calculateLineUplift(
                    tenantId, contract, slice, effectiveOn, resolvedCurrency, renewalTermMonths,
                    linePolicy, agreementPolicy, accountPolicy, contractAlreadyRenewedForDate);
            totalPriorArr = totalPriorArr.add(d.priorArr());
            totalUpliftedArr = totalUpliftedArr.add(d.upliftedArr());
            anyCapApplied |= d.capApplied();
            anyFloorApplied |= d.floorApplied();
            anyClausePrecedence |= RenewalUpliftCalculator.PRECEDENCE_CLAUSE.equals(d.upliftPrecedenceLevel());
            anyLinePrecedence |= RenewalUpliftCalculator.PRECEDENCE_LINE.equals(d.upliftPrecedenceLevel());
            if (d.startFromScratch() || RenewalUpliftCalculator.MODE_START_FROM_SCRATCH.equals(d.upliftMode())) {
                anyStartFromScratch = true;
            }
            if (!RenewalUpliftCalculator.MODE_SAME.equals(d.upliftMode())) {
                allSameMode = false;
            }
            if (nonContractedBasis == null && d.upliftBasis() != null
                    && !RenewalUpliftCalculator.BASIS_CONTRACTED_NET.equals(d.upliftBasis())) {
                nonContractedBasis = d.upliftBasis();
            }
            if (d.renewalPolicyId() != null) {
                distinctPolicyIds.add(d.renewalPolicyId());
            }
            if (firstDecision == null) {
                firstDecision = d;
            } else if (!Objects.equals(firstDecision.renewalPolicyId(), d.renewalPolicyId())
                    || !Objects.equals(firstDecision.upliftMode(), d.upliftMode())
                    || !Objects.equals(firstDecision.upliftBasis(), d.upliftBasis())
                    || !Objects.equals(firstDecision.upliftPrecedenceLevel(), d.upliftPrecedenceLevel())
                    || !decimalsEqual(firstDecision.upliftPercentPoints(), d.upliftPercentPoints())) {
                allIdenticalPolicyAndParams = false;
            }
        }

        BigDecimal aggPrior = totalPriorArr.setScale(2, RoundingMode.HALF_UP);
        BigDecimal aggUplifted = totalUpliftedArr.setScale(2, RoundingMode.HALF_UP);
        BigDecimal aggUnitScale4 = anyStartFromScratch ? null : aggUplifted.setScale(4, RoundingMode.HALF_UP);

        if (allIdenticalPolicyAndParams && firstDecision != null) {
            RenewalUpliftDecision aggregatedDecision = new RenewalUpliftDecision(
                    aggPrior,
                    aggUplifted,
                    aggUnitScale4,
                    firstDecision.upliftMode(),
                    firstDecision.upliftPercentPoints(),
                    firstDecision.upliftBasis(),
                    firstDecision.upliftPrecedenceLevel(),
                    anyCapApplied,
                    anyFloorApplied,
                    firstDecision.renewalPolicyId(),
                    firstDecision.renewalPolicyVersion(),
                    firstDecision.priceAsOf(),
                    firstDecision.modeSource(),
                    firstDecision.upliftPctSource(),
                    firstDecision.capSource(),
                    firstDecision.floorSource(),
                    firstDecision.normalizedCap(),
                    firstDecision.normalizedFloor(),
                    firstDecision.startFromScratch());
            return new AggregatedContractUplift(aggregatedDecision, resolvedCurrency, customerExternalId);
        }

        String aggMode = anyStartFromScratch
                ? RenewalUpliftCalculator.MODE_START_FROM_SCRATCH
                : (allSameMode ? RenewalUpliftCalculator.MODE_SAME : RenewalUpliftCalculator.MODE_UPLIFT_PCT);
        String aggBasis = anyStartFromScratch
                ? RenewalUpliftCalculator.BASIS_CURRENT_LIST
                : (nonContractedBasis != null ? nonContractedBasis : RenewalUpliftCalculator.BASIS_CONTRACTED_NET);
        BigDecimal effectivePct;
        if (anyStartFromScratch) {
            effectivePct = new BigDecimal("0.0000");
        } else if (aggPrior.signum() > 0) {
            effectivePct = aggUplifted.subtract(aggPrior)
                    .multiply(BigDecimal.valueOf(100))
                    .divide(aggPrior, 4, RoundingMode.HALF_UP);
        } else {
            effectivePct = new BigDecimal("0.0000");
        }
        String aggPrecedence = anyClausePrecedence
                ? RenewalUpliftCalculator.PRECEDENCE_CLAUSE
                : (anyLinePrecedence
                        ? RenewalUpliftCalculator.PRECEDENCE_LINE
                        : (firstDecision != null ? firstDecision.upliftPrecedenceLevel() : RenewalUpliftCalculator.PRECEDENCE_DEFAULT));
        UUID aggPolicyId = distinctPolicyIds.size() == 1 && firstDecision != null
                && distinctPolicyIds.contains(firstDecision.renewalPolicyId())
                && firstDecision.renewalPolicyVersion() != null && firstDecision.renewalPolicyVersion() >= 1
                ? firstDecision.renewalPolicyId()
                : null;
        Integer aggPolicyVersion = aggPolicyId != null ? firstDecision.renewalPolicyVersion() : null;

        RenewalUpliftDecision aggregatedDecision = new RenewalUpliftDecision(
                aggPrior,
                aggUplifted,
                aggUnitScale4,
                aggMode,
                effectivePct,
                aggBasis,
                aggPrecedence,
                anyCapApplied,
                anyFloorApplied,
                aggPolicyId,
                aggPolicyVersion,
                RenewalUpliftCalculator.PRICE_AS_OF_EFFECTIVE_DATE,
                aggPrecedence,
                null,
                null,
                null,
                null,
                null,
                anyStartFromScratch);
        return new AggregatedContractUplift(aggregatedDecision, resolvedCurrency, customerExternalId);
    }

    private RenewalUpliftDecision calculateLineUplift(
            UUID tenantId,
            ContractHeader contract,
            LineCommercialSlice slice,
            LocalDate effectiveOn,
            String currencyCode,
            int renewalTermMonths,
            RenewalPolicyRecord linePolicy,
            RenewalPolicyRecord agreementPolicy,
            RenewalPolicyRecord accountPolicy,
            boolean contractAlreadyRenewedForDate) {
        RenewalPolicyRung clauseRung = supplementalRungProvider
                .findClauseRung(tenantId, contract, slice.contractLineId(), effectiveOn)
                .orElse(null);
        RenewalPolicyRung rulesRung = supplementalRungProvider
                .findRulesRung(tenantId, contract, slice.contractLineId(), effectiveOn)
                .orElse(null);
        boolean upliftAlreadyApplied = slice.upliftAlreadyApplied()
                || contractAlreadyRenewedForDate
                || supplementalRungProvider.isUpliftAlreadyApplied(
                        tenantId, contract, slice.contractLineId(), effectiveOn);

        return upliftCalculator.resolveFiveRungWithContext(
                currencyCode,
                renewalTermMonths,
                slice.exitNetUnit(),
                slice.quantity(),
                slice.billingPeriodsPerYear(),
                effectiveOn,
                clauseRung,
                RenewalPolicyRung.fromRecord(RenewalUpliftCalculator.PRECEDENCE_LINE, linePolicy),
                RenewalPolicyRung.fromRecord(RenewalUpliftCalculator.PRECEDENCE_AGREEMENT, agreementPolicy),
                RenewalPolicyRung.fromRecord(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT, accountPolicy),
                rulesRung,
                upliftAlreadyApplied,
                slice.priorListUnit(),
                slice.productExternalId());
    }

    private boolean hasAppliedRenewalForEffectiveDate(UUID tenantId, UUID contractId, LocalDate effectiveOn) {
        if (appliedRenewalLookup == null || effectiveOn == null || contractId == null) {
            return false;
        }
        return appliedRenewalLookup.hasAppliedRenewalForEffectiveDate(tenantId, contractId, effectiveOn);
    }

    /**
     * Fails closed before {@code INSERT INTO renewal_opportunities} against all V1_29 {@code CHECK}
     * constraints so unsupported modes/bases/precedence/negative percentages or {@code START_FROM_SCRATCH}
     * return clean HTTP 422 errors rather than raw PostgreSQL constraint violations.
     */
    private static RenewalUpliftDecision validateForLedgerPersistence(RenewalUpliftDecision uplift) {
        if (uplift.startFromScratch()
                || RenewalUpliftCalculator.MODE_START_FROM_SCRATCH.equals(uplift.upliftMode())) {
            throw new BusinessException(
                    "START_FROM_SCRATCH renewals cannot be persisted as term-inheriting renewal opportunities",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "START_FROM_SCRATCH_REQUIRES_SCRATCH_MODE");
        }
        if (uplift.upliftMode() == null || !V1_29_ALLOWED_MODES.contains(uplift.upliftMode())) {
            throw new BusinessException(
                    "Renewal opportunity ledger does not support uplift mode " + uplift.upliftMode(),
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNSUPPORTED_RENEWAL_OPPORTUNITY_MODE");
        }
        if (!RenewalUpliftCalculator.BASIS_CONTRACTED_NET.equals(uplift.upliftBasis())) {
            throw new BusinessException(
                    "Renewal opportunity ledger requires CONTRACTED_NET uplift basis, got " + uplift.upliftBasis(),
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNSUPPORTED_RENEWAL_OPPORTUNITY_BASIS");
        }
        if (uplift.upliftPrecedenceLevel() == null
                || !V1_29_ALLOWED_PRECEDENCE.contains(uplift.upliftPrecedenceLevel())) {
            throw new BusinessException(
                    "Renewal opportunity ledger does not support precedence level " + uplift.upliftPrecedenceLevel(),
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNSUPPORTED_RENEWAL_OPPORTUNITY_PRECEDENCE");
        }
        if (uplift.upliftPercentPoints() != null
                && (uplift.upliftPercentPoints().signum() < 0
                || uplift.upliftPercentPoints().compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new BusinessException(
                    "Renewal opportunity uplift percent " + uplift.upliftPercentPoints()
                            + " is outside V1_29 ledger bounds [0, 100]",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNSUPPORTED_RENEWAL_OPPORTUNITY_PERCENT");
        }
        return uplift;
    }

    private static boolean decimalsEqual(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private void collectSlicesForSubscription(
            Subscription subscription,
            List<ContractLine> activeLines,
            int totalActiveSubscriptions,
            Map<UUID, ContractLine> lineById,
            Map<String, ContractLine> lineByAcceptedUuid,
            List<LineCommercialSlice> target) {
        List<SubscriptionRatePeriod> periods = subscription.getId() == null
                ? List.of()
                : ratePeriodRepository
                        .findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(
                                subscription.getId())
                        .stream()
                        .filter(p -> !p.isRetired())
                        .toList();

        if (periods.isEmpty()) {
            throw new BusinessException(
                    "Subscription " + subscription.getId() + " has no active rate period for renewal uplift resolution",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNRESOLVED_BASIS");
        }

        Map<String, SubscriptionRatePeriod> exitByLine = new LinkedHashMap<>();
        for (SubscriptionRatePeriod period : periods) {
            String lineKey = period.getAcceptedLineUuid() == null ? "" : period.getAcceptedLineUuid().trim();
            SubscriptionRatePeriod current = exitByLine.get(lineKey);
            if (current == null || isLaterPeriod(period, current)) {
                exitByLine.put(lineKey, period);
            }
        }
        for (Map.Entry<String, SubscriptionRatePeriod> entry : exitByLine.entrySet()) {
            SubscriptionRatePeriod exit = entry.getValue();
            BigDecimal exitUnit = exit.getNetUnitPrice();
            BigDecimal qty = exit.getQuantity();
            Integer periodsPerYear = billingPeriodsPerYear(exit, exitUnit, qty);
            if (exitUnit == null || exitUnit.signum() < 0
                    || qty == null || qty.signum() <= 0
                    || periodsPerYear == null) {
                throw new BusinessException(
                        "Exit rate period for subscription " + subscription.getId()
                                + " is missing netUnitPrice, positive quantity, or supported billingFrequency",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "UNRESOLVED_BASIS");
            }
            UUID matchedLineId = null;
            if (!entry.getKey().isEmpty() && lineByAcceptedUuid.containsKey(entry.getKey())) {
                matchedLineId = lineByAcceptedUuid.get(entry.getKey()).getId();
            } else if (subscription.getContractLineId() != null && lineById.containsKey(subscription.getContractLineId())) {
                matchedLineId = subscription.getContractLineId();
            } else if (activeLines.size() == 1 && totalActiveSubscriptions == 1 && exitByLine.size() == 1) {
                matchedLineId = activeLines.getFirst().getId();
            }
            boolean alreadyApplied = hasAppliedUpliftExplanation(exit.getExplanationCodes());
            BigDecimal priorListUnit = derivePriorListUnit(exit, exitUnit);
            target.add(new LineCommercialSlice(
                    matchedLineId,
                    exit.getProductExternalId(),
                    exitUnit,
                    qty,
                    periodsPerYear,
                    alreadyApplied,
                    priorListUnit));
        }
    }

    /**
     * Derives {@code priorListUnit} strictly from real exit-period discount/gross evidence
     * ({@code discountRate} in {@code [0, 1)} or {@code grossPeriodAmount / periodAmount}).
     * Returns {@code null} when no real list/discount evidence exists so {@code pricing-service}
     * preserves fail-closed unresolved behavior rather than fabricating a list price.
     */
    private static BigDecimal derivePriorListUnit(SubscriptionRatePeriod exit, BigDecimal exitUnit) {
        if (exitUnit == null || exitUnit.signum() <= 0) {
            return null;
        }
        BigDecimal discountRate = exit.getDiscountRate();
        if (discountRate != null && discountRate.signum() >= 0 && discountRate.compareTo(BigDecimal.ONE) < 0) {
            BigDecimal netFactor = BigDecimal.ONE.subtract(discountRate);
            if (netFactor.signum() > 0) {
                return exitUnit.divide(netFactor, 4, RoundingMode.HALF_UP);
            }
        }
        BigDecimal gross = exit.getGrossPeriodAmount();
        BigDecimal netPeriod = exit.getPeriodAmount();
        if (gross != null && gross.signum() > 0 && netPeriod != null && netPeriod.signum() > 0) {
            return exitUnit.multiply(gross).divide(netPeriod, 4, RoundingMode.HALF_UP);
        }
        return null;
    }

    private static Integer billingPeriodsPerYear(
            SubscriptionRatePeriod exit, BigDecimal exitUnit, BigDecimal qty) {
        String billingFrequency = exit.getBillingFrequency();
        if (billingFrequency != null && !billingFrequency.isBlank()) {
            return switch (billingFrequency.trim().toUpperCase()) {
                case "MONTHLY" -> 12;
                case "QUARTERLY" -> 4;
                case "SEMI_ANNUAL", "SEMIANNUAL", "SEMI-ANNUAL" -> 2;
                case "ANNUAL", "ANNUALLY", "YEARLY" -> 1;
                default -> null;
            };
        }
        if (exit.getAnnualRunRate() != null && exitUnit != null && exitUnit.signum() > 0
                && qty != null && qty.signum() > 0) {
            BigDecimal basePerPeriod = exitUnit.multiply(qty);
            if (basePerPeriod.signum() > 0) {
                for (int candidate : new int[]{1, 2, 4, 12}) {
                    BigDecimal expected = basePerPeriod.multiply(BigDecimal.valueOf(candidate))
                            .setScale(2, RoundingMode.HALF_UP);
                    if (expected.subtract(exit.getAnnualRunRate()).abs().compareTo(new BigDecimal("0.02")) <= 0) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    private static boolean hasAppliedUpliftExplanation(List<String> explanationCodes) {
        if (explanationCodes == null || explanationCodes.isEmpty()) {
            return false;
        }
        return explanationCodes.stream()
                .filter(Objects::nonNull)
                .map(code -> code.trim().toUpperCase())
                .anyMatch(UPLIFT_APPLIED_EXPLANATION_CODES::contains);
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

    private record LineCommercialSlice(
            UUID contractLineId,
            String productExternalId,
            BigDecimal exitNetUnit,
            BigDecimal quantity,
            int billingPeriodsPerYear,
            boolean upliftAlreadyApplied,
            BigDecimal priorListUnit) {
    }

    private record AggregatedContractUplift(
            RenewalUpliftDecision decision,
            String currencyCode,
            String customerExternalId) {
    }
}
