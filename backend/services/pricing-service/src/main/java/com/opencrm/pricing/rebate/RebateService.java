package com.opencrm.pricing.rebate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.rebate.RebateDtos.AccrueRebateRequest;
import com.opencrm.pricing.rebate.RebateDtos.CurrencyRebateBalance;
import com.opencrm.pricing.rebate.RebateDtos.DefineRebateProgramRequest;
import com.opencrm.pricing.rebate.RebateDtos.PartnerRebateBalanceDto;
import com.opencrm.pricing.rebate.RebateDtos.ProgramBalanceSummary;
import com.opencrm.pricing.rebate.RebateDtos.RebateAccrualDto;
import com.opencrm.pricing.rebate.RebateDtos.RebateProgramDto;
import com.opencrm.pricing.rebate.RebateDtos.RebateTier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * DRG-499 (BC-16-04) Partner Rebate Programs &amp; Append-Only Accrual Ledger service.
 *
 * <p>Enforces tenant isolation, ISO 4217 single-currency rounding via {@link CurrencyRounding},
 * idempotent accrual keyed by {@code (tenantId, programId, idempotencyKey)}, fail-closed
 * currency/status/effective-window checks, and single-currency grouped partner balances.</p>
 */
@Service
public class RebateService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String VALIDATION_ERROR = "REBATE_VALIDATION_ERROR";
    public static final String INVALID_CURRENCY = "INVALID_CURRENCY";
    public static final String INVALID_EFFECTIVE_WINDOW = "INVALID_EFFECTIVE_WINDOW";
    public static final String INVALID_REBATE_RATE = "INVALID_REBATE_RATE";
    public static final String INVALID_REBATE_TIERS = "INVALID_REBATE_TIERS";
    public static final String PROGRAM_CODE_EXISTS = "REBATE_PROGRAM_CODE_EXISTS";
    public static final String PROGRAM_OVERLAP = "REBATE_PROGRAM_OVERLAP";
    public static final String CURRENCY_MISMATCH = "REBATE_CURRENCY_MISMATCH";
    public static final String PARTNER_MISMATCH = "REBATE_PARTNER_MISMATCH";
    public static final String PROGRAM_INACTIVE = "REBATE_PROGRAM_INACTIVE";

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";
    private static final TypeReference<List<RebateTier>> TIER_LIST_TYPE = new TypeReference<>() {};

    private final RebateProgramRepository programRepository;
    private final RebateAccrualRepository accrualRepository;
    private final CurrencyRounding currencyRounding;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final ObjectProvider<PlatformTransactionManager> transactionManagerProvider;
    private final ObjectMapper objectMapper;

    @Autowired
    public RebateService(
            RebateProgramRepository programRepository,
            RebateAccrualRepository accrualRepository,
            CurrencyRounding currencyRounding,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this.programRepository = programRepository;
        this.accrualRepository = accrualRepository;
        this.currencyRounding = currencyRounding;
        this.eventPublisher = eventPublisher;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.transactionManagerProvider = transactionManagerProvider;
        this.objectMapper = new ObjectMapper();
    }

    public RebateService(
            RebateProgramRepository programRepository,
            RebateAccrualRepository accrualRepository,
            CurrencyRounding currencyRounding,
            ApplicationEventPublisher eventPublisher,
            Clock clock) {
        this(programRepository, accrualRepository, currencyRounding, eventPublisher, clock, null);
    }

    @Transactional
    public RebateProgramDto defineProgram(String tenantId, String actorId, DefineRebateProgramRequest request) {
        String normalizedTenant = requireTenant(tenantId);
        String normalizedActor = requireActor(actorId);
        if (request == null) {
            throw unprocessable("Rebate program request is required", VALIDATION_ERROR);
        }

        String partnerId = requireText(request.partnerId(), "partnerId");
        String programCode = requireText(request.programCode(), "programCode");
        String name = requireText(request.name(), "name");
        String currency = requireValidCurrency(request.currency());
        RebateType rebateType = request.rebateType();
        if (rebateType == null) {
            throw unprocessable("rebateType is required", VALIDATION_ERROR);
        }
        LocalDate effectiveFrom = request.effectiveFrom();
        LocalDate effectiveTo = request.effectiveTo();
        if (effectiveFrom == null) {
            throw unprocessable("effectiveFrom is required", INVALID_EFFECTIVE_WINDOW);
        }
        if (effectiveTo != null && effectiveTo.isBefore(effectiveFrom)) {
            throw unprocessable("effectiveTo must not be before effectiveFrom", INVALID_EFFECTIVE_WINDOW);
        }

        RebateProgramStatus status = request.status() != null ? request.status() : RebateProgramStatus.ACTIVE;

        BigDecimal storedRate = null;
        String storedTiersJson = null;
        List<RebateTier> normalizedTiers = List.of();
        switch (rebateType) {
            case PERCENT_OF_NET -> {
                if (request.ratePct() == null
                        || request.ratePct().compareTo(BigDecimal.ZERO) < 0
                        || request.ratePct().compareTo(ONE_HUNDRED) > 0) {
                    throw unprocessable("PERCENT_OF_NET requires ratePct between 0 and 100", INVALID_REBATE_RATE);
                }
                storedRate = request.ratePct().setScale(4, RoundingMode.HALF_UP);
            }
            case FLAT_PER_CONTRACT -> {
                if (request.ratePct() == null || request.ratePct().compareTo(BigDecimal.ZERO) < 0) {
                    throw unprocessable("FLAT_PER_CONTRACT requires non-negative ratePct amount", INVALID_REBATE_RATE);
                }
                storedRate = currencyRounding.round(request.ratePct(), currency);
            }
            case TIERED_VOLUME -> {
                normalizedTiers = validateAndSortTiers(request.tiers());
                storedTiersJson = serializeTiers(normalizedTiers);
            }
        }

        if (programRepository.findByTenantIdAndProgramCode(normalizedTenant, programCode).isPresent()) {
            throw new BusinessException("Rebate program code already exists: " + programCode,
                    HttpStatus.CONFLICT, PROGRAM_CODE_EXISTS);
        }

        if (status == RebateProgramStatus.ACTIVE) {
            List<RebateProgram> siblings = programRepository
                    .findByTenantIdAndPartnerIdAndCurrency(normalizedTenant, partnerId, currency);
            boolean overlaps = siblings.stream()
                    .filter(existing -> existing.getStatus() == RebateProgramStatus.ACTIVE)
                    .filter(existing -> existing.getRebateType() == rebateType)
                    .anyMatch(existing -> windowsOverlap(
                            existing.getEffectiveFrom(), existing.getEffectiveTo(), effectiveFrom, effectiveTo));
            if (overlaps) {
                throw new BusinessException("Active rebate program effective window overlaps an existing program",
                        HttpStatus.CONFLICT, PROGRAM_OVERLAP);
            }
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        RebateProgram entity = RebateProgram.builder()
                .id(UUID.randomUUID())
                .tenantId(normalizedTenant)
                .partnerId(partnerId)
                .programCode(programCode)
                .name(name)
                .currency(currency)
                .rebateType(rebateType)
                .ratePct(storedRate)
                .tiersJson(storedTiersJson)
                .effectiveFrom(effectiveFrom)
                .effectiveTo(effectiveTo)
                .status(status)
                .createdBy(normalizedActor)
                .createdAt(now)
                .updatedAt(now)
                .build();

        RebateProgram saved = programRepository.saveAndFlush(entity);
        return toProgramDto(saved, normalizedTiers);
    }

    @Transactional(readOnly = true)
    public List<RebateProgramDto> listPrograms(String tenantId, String partnerId) {
        String normalizedTenant = requireTenant(tenantId);
        String trimmedPartner = blankToNull(partnerId);
        List<RebateProgram> rows = trimmedPartner == null
                ? programRepository.findByTenantIdOrderByCreatedAtDesc(normalizedTenant)
                : programRepository.findByTenantIdAndPartnerIdOrderByCreatedAtDesc(normalizedTenant, trimmedPartner);
        return rows.stream()
                .filter(p -> normalizedTenant.equals(p.getTenantId()))
                .map(p -> toProgramDto(p, deserializeTiers(p.getTiersJson())))
                .toList();
    }

    @Transactional(readOnly = true)
    public RebateProgramDto getProgram(String tenantId, UUID id) {
        String normalizedTenant = requireTenant(tenantId);
        if (id == null) {
            throw unprocessable("Program id is required", VALIDATION_ERROR);
        }
        RebateProgram program = programRepository.findByIdAndTenantId(id, normalizedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("RebateProgram", id.toString()));
        return toProgramDto(program, deserializeTiers(program.getTiersJson()));
    }

    /**
     * Accrues a partner rebate idempotently per {@code (tenantId, programId, idempotencyKey)}.
     *
     * <p>The accrual insert runs in an isolated {@code PROPAGATION_REQUIRES_NEW} transaction so a
     * concurrent duplicate-key {@link DataIntegrityViolationException} rolls back only the inner
     * attempt (avoiding PostgreSQL {@code 25P02} aborted-transaction state and preserving any outer
     * transaction) before re-reading the winning persisted accrual in a fresh read-only transaction.</p>
     */
    public RebateAccrualDto accrueRebate(String tenantId, String actorId, AccrueRebateRequest request) {
        String normalizedTenant = requireTenant(tenantId);
        String normalizedActor = requireActor(actorId);
        if (request == null || request.programId() == null) {
            throw unprocessable("programId and accrual payload are required", VALIDATION_ERROR);
        }
        String partnerId = requireText(request.partnerId(), "partnerId");
        String contractId = requireText(request.contractId(), "contractId");
        String idempotencyKey = requireText(request.idempotencyKey(), "idempotencyKey");
        String currency = requireValidCurrency(request.currency());
        if (request.eligibleAmount() == null || request.eligibleAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw unprocessable("eligibleAmount must be non-negative", VALIDATION_ERROR);
        }

        RebateProgram program = findProgramInFreshReadOnlyTx(request.programId(), normalizedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("RebateProgram", request.programId().toString()));

        Optional<RebateAccrual> existing = findExistingAccrualInFreshReadOnlyTx(
                normalizedTenant, program.getId(), idempotencyKey);
        if (existing.isPresent()) {
            return toAccrualDto(existing.get(), true);
        }

        if (!program.getPartnerId().equals(partnerId)) {
            throw unprocessable("Partner " + partnerId + " does not match program partner", PARTNER_MISMATCH);
        }
        if (!program.getCurrency().equalsIgnoreCase(currency)) {
            throw unprocessable("Accrual currency " + currency + " does not match program currency "
                    + program.getCurrency(), CURRENCY_MISMATCH);
        }

        LocalDate activationDate = request.activationDate() != null
                ? request.activationDate()
                : LocalDate.now(clock);
        if (program.getStatus() != RebateProgramStatus.ACTIVE
                || activationDate.isBefore(program.getEffectiveFrom())
                || (program.getEffectiveTo() != null && activationDate.isAfter(program.getEffectiveTo()))) {
            throw unprocessable("Rebate program is inactive or outside effective dates on " + activationDate,
                    PROGRAM_INACTIVE);
        }

        BigDecimal normalizedEligible = currencyRounding.round(request.eligibleAmount(), currency);
        AccrualComputation computation = computeAccrual(program, normalizedEligible, currency);
        Instant accruedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);

        RebateAccrual accrual = RebateAccrual.builder()
                .id(UUID.randomUUID())
                .tenantId(normalizedTenant)
                .programId(program.getId())
                .partnerId(partnerId)
                .contractId(contractId)
                .idempotencyKey(idempotencyKey)
                .eligibleAmount(normalizedEligible)
                .accruedAmount(computation.accruedAmount())
                .currency(currency)
                .appliedRatePct(computation.appliedRatePct())
                .accruedAt(accruedAt)
                .recordedBy(normalizedActor)
                .build();

        RebateAccrual saved;
        try {
            saved = saveAccrualInNewTx(accrual);
        } catch (DataIntegrityViolationException ex) {
            Optional<RebateAccrual> concurrent = findExistingAccrualInFreshReadOnlyTx(
                    normalizedTenant, program.getId(), idempotencyKey);
            if (concurrent.isPresent()) {
                return toAccrualDto(concurrent.get(), true);
            }
            throw ex;
        }

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new RebateAccruedEvent(
                    saved.getId(),
                    saved.getTenantId(),
                    saved.getProgramId(),
                    saved.getPartnerId(),
                    saved.getContractId(),
                    saved.getIdempotencyKey(),
                    saved.getEligibleAmount(),
                    saved.getAccruedAmount(),
                    saved.getCurrency(),
                    saved.getAppliedRatePct(),
                    saved.getAccruedAt()));
        }
        return toAccrualDto(saved, false);
    }

    private RebateAccrual saveAccrualInNewTx(RebateAccrual accrual) {
        PlatformTransactionManager txManager = transactionManagerProvider == null
                ? null
                : transactionManagerProvider.getIfAvailable();
        if (txManager == null) {
            return accrualRepository.saveAndFlush(accrual);
        }
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(_ -> accrualRepository.saveAndFlush(accrual));
    }

    private Optional<RebateProgram> findProgramInFreshReadOnlyTx(UUID programId, String tenantId) {
        PlatformTransactionManager txManager = transactionManagerProvider == null
                ? null
                : transactionManagerProvider.getIfAvailable();
        if (txManager == null) {
            return programRepository.findByIdAndTenantId(programId, tenantId);
        }
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(true);
        Optional<RebateProgram> found = template.execute(_ -> programRepository.findByIdAndTenantId(programId, tenantId));
        return found != null ? found : Optional.empty();
    }

    private Optional<RebateAccrual> findExistingAccrualInFreshReadOnlyTx(
            String tenantId,
            UUID programId,
            String idempotencyKey) {
        PlatformTransactionManager txManager = transactionManagerProvider == null
                ? null
                : transactionManagerProvider.getIfAvailable();
        if (txManager == null) {
            return accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(tenantId, programId, idempotencyKey);
        }
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(true);
        Optional<RebateAccrual> found = template.execute(_ ->
                accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(tenantId, programId, idempotencyKey));
        return found != null ? found : Optional.empty();
    }

    @Transactional(readOnly = true)
    public PartnerRebateBalanceDto getPartnerBalance(String tenantId, String partnerId) {
        String normalizedTenant = requireTenant(tenantId);
        String normalizedPartner = requireText(partnerId, "partnerId");

        List<RebateAccrual> accruals = accrualRepository
                .findByTenantIdAndPartnerIdOrderByAccruedAtAsc(normalizedTenant, normalizedPartner).stream()
                .filter(a -> normalizedTenant.equals(a.getTenantId()))
                .toList();

        Map<UUID, RebateProgram> programsById = new HashMap<>();
        for (RebateProgram p : programRepository.findByTenantIdAndPartnerIdOrderByCreatedAtDesc(
                normalizedTenant, normalizedPartner)) {
            if (normalizedTenant.equals(p.getTenantId())) {
                programsById.put(p.getId(), p);
            }
        }

        Map<String, List<RebateAccrual>> byCurrency = new TreeMap<>();
        for (RebateAccrual accrual : accruals) {
            byCurrency.computeIfAbsent(accrual.getCurrency(), _ -> new ArrayList<>()).add(accrual);
        }

        List<CurrencyRebateBalance> currencyBalances = new ArrayList<>();
        for (Map.Entry<String, List<RebateAccrual>> entry : byCurrency.entrySet()) {
            String currency = entry.getKey();
            List<RebateAccrual> currencyRows = entry.getValue();
            BigDecimal currencyTotal = BigDecimal.ZERO;
            Map<UUID, List<RebateAccrual>> byProgram = new HashMap<>();
            for (RebateAccrual row : currencyRows) {
                currencyTotal = currencyTotal.add(row.getAccruedAmount());
                byProgram.computeIfAbsent(row.getProgramId(), _ -> new ArrayList<>()).add(row);
            }

            List<ProgramBalanceSummary> programSummaries = byProgram.entrySet().stream()
                    .map(pEntry -> {
                        UUID progId = pEntry.getKey();
                        List<RebateAccrual> progRows = pEntry.getValue();
                        BigDecimal progTotal = progRows.stream()
                                .map(rebateAccrual -> rebateAccrual.getAccruedAmount())
                                .reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
                        RebateProgram prog = programsById.get(progId);
                        return new ProgramBalanceSummary(
                                progId,
                                prog == null ? progId.toString() : prog.getProgramCode(),
                                prog == null ? progId.toString() : prog.getName(),
                                currency,
                                currencyRounding.round(progTotal, currency),
                                progRows.size());
                    })
                    .sorted(Comparator.comparing((ProgramBalanceSummary programBalanceSummary) -> programBalanceSummary.programCode()))
                    .toList();

            currencyBalances.add(new CurrencyRebateBalance(
                    currency,
                    currencyRounding.round(currencyTotal, currency),
                    currencyRows.size(),
                    programSummaries));
        }

        return new PartnerRebateBalanceDto(normalizedTenant, normalizedPartner, currencyBalances);
    }

    private AccrualComputation computeAccrual(RebateProgram program, BigDecimal eligibleAmount, String currency) {
        return switch (program.getRebateType()) {
            case PERCENT_OF_NET -> {
                BigDecimal rate = program.getRatePct() == null ? BigDecimal.ZERO : program.getRatePct();
                BigDecimal raw = eligibleAmount.multiply(rate).divide(ONE_HUNDRED, 10, RoundingMode.HALF_UP);
                yield new AccrualComputation(currencyRounding.round(raw, currency), rate.setScale(4, RoundingMode.HALF_UP));
            }
            case FLAT_PER_CONTRACT -> {
                BigDecimal flat = program.getRatePct() == null ? BigDecimal.ZERO : program.getRatePct();
                yield new AccrualComputation(currencyRounding.round(flat, currency), BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
            }
            case TIERED_VOLUME -> {
                List<RebateTier> tiers = deserializeTiers(program.getTiersJson());
                RebateTier matched = selectTier(tiers, eligibleAmount);
                BigDecimal rate = matched == null ? BigDecimal.ZERO : matched.ratePct();
                BigDecimal raw = eligibleAmount.multiply(rate).divide(ONE_HUNDRED, 10, RoundingMode.HALF_UP);
                yield new AccrualComputation(currencyRounding.round(raw, currency), rate.setScale(4, RoundingMode.HALF_UP));
            }
        };
    }

    private static RebateTier selectTier(List<RebateTier> tiers, BigDecimal eligibleAmount) {
        RebateTier selected = null;
        for (RebateTier tier : tiers) {
            boolean geMin = eligibleAmount.compareTo(tier.minAmount()) >= 0;
            boolean leMax = tier.maxAmount() == null || eligibleAmount.compareTo(tier.maxAmount()) <= 0;
            if (geMin && leMax) {
                selected = tier;
            }
        }
        return selected;
    }

    private List<RebateTier> validateAndSortTiers(List<RebateTier> tiers) {
        if (tiers == null || tiers.isEmpty()) {
            throw unprocessable("TIERED_VOLUME requires at least one tier", INVALID_REBATE_TIERS);
        }
        List<RebateTier> sorted = new ArrayList<>(tiers);
        for (RebateTier tier : sorted) {
            if (tier == null || tier.minAmount() == null || tier.ratePct() == null) {
                throw unprocessable("Each rebate tier requires minAmount and ratePct", INVALID_REBATE_TIERS);
            }
            if (tier.minAmount().compareTo(BigDecimal.ZERO) < 0) {
                throw unprocessable("Tier minAmount must be non-negative", INVALID_REBATE_TIERS);
            }
            if (tier.maxAmount() != null && tier.maxAmount().compareTo(tier.minAmount()) <= 0) {
                throw unprocessable("Tier maxAmount must be strictly greater than minAmount", INVALID_REBATE_TIERS);
            }
            if (tier.ratePct().compareTo(BigDecimal.ZERO) < 0 || tier.ratePct().compareTo(ONE_HUNDRED) > 0) {
                throw unprocessable("Tier ratePct must be between 0 and 100", INVALID_REBATE_TIERS);
            }
        }
        sorted.sort(Comparator.comparing((RebateTier rebateTier) -> rebateTier.minAmount()));
        for (int i = 1; i < sorted.size(); i++) {
            RebateTier prev = sorted.get(i - 1);
            RebateTier curr = sorted.get(i);
            if (prev.maxAmount() == null || curr.minAmount().compareTo(prev.maxAmount()) < 0) {
                throw unprocessable("Rebate volume tiers must not overlap", INVALID_REBATE_TIERS);
            }
        }
        return List.copyOf(sorted);
    }

    private String serializeTiers(List<RebateTier> tiers) {
        try {
            return objectMapper.writeValueAsString(tiers);
        } catch (JsonProcessingException ex) {
            throw unprocessable("Unable to serialize rebate tiers", INVALID_REBATE_TIERS);
        }
    }

    private List<RebateTier> deserializeTiers(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, TIER_LIST_TYPE);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Corrupt tiers_json on rebate program", ex);
        }
    }

    private static boolean windowsOverlap(LocalDate aFrom, LocalDate aTo, LocalDate bFrom, LocalDate bTo) {
        boolean aBeforeB = aTo != null && aTo.isBefore(bFrom);
        boolean bBeforeA = bTo != null && bTo.isBefore(aFrom);
        return !aBeforeB && !bBeforeA;
    }

    private String requireValidCurrency(String raw) {
        String code = requireText(raw, "currency").toUpperCase(Locale.ROOT);
        try {
            CurrencyRounding.fractionDigitsOf(code);
        } catch (IllegalArgumentException ex) {
            throw unprocessable("Invalid ISO 4217 currency: " + code, INVALID_CURRENCY);
        }
        return code;
    }

    private static String requireTenant(String tenantId) {
        String trimmed = blankToNull(tenantId);
        if (trimmed == null) {
            throw new BusinessException("Tenant is not on the verified token", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return trimmed;
    }

    private static String requireActor(String actorId) {
        String trimmed = blankToNull(actorId);
        if (trimmed == null || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(trimmed)) {
            throw new BusinessException("Verified principal actor is required", HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        return trimmed;
    }

    private static String requireText(String value, String field) {
        String trimmed = blankToNull(value);
        if (trimmed == null) {
            throw unprocessable(field + " is required", VALIDATION_ERROR);
        }
        return trimmed;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BusinessException unprocessable(String message, String code) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, code);
    }

    private static RebateProgramDto toProgramDto(RebateProgram p, List<RebateTier> tiers) {
        return new RebateProgramDto(
                p.getId(),
                p.getTenantId(),
                p.getPartnerId(),
                p.getProgramCode(),
                p.getName(),
                p.getCurrency(),
                p.getRebateType(),
                p.getRatePct(),
                tiers,
                p.getEffectiveFrom(),
                p.getEffectiveTo(),
                p.getStatus(),
                p.getCreatedBy(),
                p.getCreatedAt(),
                p.getUpdatedAt());
    }

    private static RebateAccrualDto toAccrualDto(RebateAccrual a, boolean idempotentReplay) {
        return new RebateAccrualDto(
                a.getId(),
                a.getTenantId(),
                a.getProgramId(),
                a.getPartnerId(),
                a.getContractId(),
                a.getIdempotencyKey(),
                a.getEligibleAmount(),
                a.getAccruedAmount(),
                a.getCurrency(),
                a.getAppliedRatePct(),
                a.getAccruedAt(),
                a.getRecordedBy(),
                idempotentReplay);
    }

    private record AccrualComputation(BigDecimal accruedAmount, BigDecimal appliedRatePct) {
    }
}
