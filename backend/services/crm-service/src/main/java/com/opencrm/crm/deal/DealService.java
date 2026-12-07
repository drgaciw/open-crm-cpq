package com.opencrm.crm.deal;

import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import com.opencrm.crm.config.RecordOwner;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.fx.CurrencyCodes;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.outbox.CrmDomainEvents;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * Service for managing deals.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class DealService {

    private final DealRepository dealRepository;
    private final ContactRepository contactRepository;
    private final OrganizationRepository organizationRepository;
    private final DealMapper dealMapper;
    private final DealCurrencyConverter currencyConverter;
    private final CrmDomainEvents domainEvents;

    /**
     * Create a new deal.
     */
    public DealDto create(DealCreateRequest request) {
        log.debug("Creating deal with name: {}", request.getName());

        Deal deal = dealMapper.toEntity(request);
        deal.setOwnerId(RecordOwner.ownerOrCaller(deal.getOwnerId()));

        // Set primary contact if provided
        if (request.getPrimaryContactId() != null) {
            Contact contact = contactRepository.findById(request.getPrimaryContactId())
                    .orElseThrow(() -> new ResourceNotFoundException("Contact", request.getPrimaryContactId()));
            deal.setPrimaryContact(contact);

            // If contact has an organization and no organizationId is provided, use contact's organization
            if (request.getOrganizationId() == null && contact.getOrganization() != null) {
                deal.setOrganization(contact.getOrganization());
            }
        }

        // Set organization if provided
        if (request.getOrganizationId() != null) {
            Organization org = organizationRepository.findById(request.getOrganizationId())
                    .orElseThrow(() -> new ResourceNotFoundException("Organization", request.getOrganizationId()));
            deal.setOrganization(org);
        }

        currencyConverter.freeze(deal);

        Deal saved = dealRepository.save(deal);
        domainEvents.dealCreated(saved);
        log.info("Created deal with ID: {}", saved.getId());

        return dealMapper.toDto(saved);
    }

    /**
     * DRG-462 / BC-07-05 Slice 3: creates a {@link DealType#RENEWAL} opportunity in {@link DealStage#PROSPECTING}
     * from a CAM {@link RenewalOpportunityCreatedEvent}, resolving the customer organization when present, recording
     * BC-09 uplift provenance, and emitting {@code DealCreated} via {@link CrmDomainEvents}.
     */
    public Deal createRenewalDeal(RenewalOpportunityCreatedEvent event, String dedupeKey) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(dedupeKey, "dedupeKey");

        Organization organization = hasText(event.customerAccountId())
                ? organizationRepository.findByUuidIgnoreCase(event.customerAccountId().trim()).orElse(null)
                : null;
        String currency = hasText(event.currencyCode()) ? event.currencyCode().trim() : "USD";

        Deal deal = Deal.builder()
                .name(buildRenewalDealName(event))
                .organization(organization)
                .type(DealType.RENEWAL)
                .stage(DealStage.PROSPECTING)
                .probability(10)
                .amount(event.upliftedArr())
                .currency(currency)
                .expectedCloseDate(event.currentEndDate())
                .termMonths(event.renewalTermMonths())
                .sourceContractId(trimToNull(event.contractId()))
                .sourceTermEnd(event.currentEndDate())
                .renewalOpportunityId(trimToNull(event.renewalOpportunityId()))
                .renewalDedupeKey(dedupeKey)
                .description(buildRenewalUpliftProvenance(event, currency))
                .build();

        currencyConverter.freeze(deal, event.createdAt());

        Deal saved = dealRepository.saveAndFlush(deal);
        domainEvents.dealCreated(saved);
        log.info("Created CRM renewal deal {} (contractId={}, renewalOpportunityId={}, orgLinked={}, amount={} {})",
                saved.getUuid(),
                saved.getSourceContractId(),
                saved.getRenewalOpportunityId(),
                organization != null,
                saved.getAmount(),
                saved.getCurrency());
        return saved;
    }

    private static String buildRenewalDealName(RenewalOpportunityCreatedEvent event) {
        String label = hasText(event.contractNumber())
                ? event.contractNumber().trim()
                : (hasText(event.contractId()) ? event.contractId().trim() : "Contract");
        if (event.currentEndDate() != null) {
            return "Renewal - " + label + " (" + event.currentEndDate() + ")";
        }
        return "Renewal - " + label;
    }

    private static String buildRenewalUpliftProvenance(RenewalOpportunityCreatedEvent event, String currency) {
        StringJoiner joiner = new StringJoiner("; ");
        joiner.add("source=CAM_RENEWAL_OPPORTUNITY");
        if (hasText(event.contractNumber())) {
            joiner.add("contractNumber=" + event.contractNumber().trim());
        }
        if (hasText(event.contractId())) {
            joiner.add("contractId=" + event.contractId().trim());
        }
        if (hasText(event.renewalOpportunityId())) {
            joiner.add("renewalOpportunityId=" + event.renewalOpportunityId().trim());
        }
        if (event.priorArr() != null) {
            joiner.add("priorArr=" + event.priorArr().toPlainString() + " " + currency);
        }
        if (event.upliftedArr() != null) {
            joiner.add("upliftedArr=" + event.upliftedArr().toPlainString() + " " + currency);
        }
        if (hasText(event.upliftMode())) {
            joiner.add("upliftMode=" + event.upliftMode().trim());
        }
        if (event.upliftPercentPoints() != null) {
            joiner.add("upliftPercentPoints=" + event.upliftPercentPoints().toPlainString());
        }
        if (hasText(event.upliftBasis())) {
            joiner.add("upliftBasis=" + event.upliftBasis().trim());
        }
        if (hasText(event.upliftPrecedenceLevel())) {
            joiner.add("upliftPrecedenceLevel=" + event.upliftPrecedenceLevel().trim());
        }
        if (event.capApplied() != null) {
            joiner.add("capApplied=" + event.capApplied());
        }
        if (event.floorApplied() != null) {
            joiner.add("floorApplied=" + event.floorApplied());
        }
        if (hasText(event.renewalPolicyId())) {
            joiner.add("renewalPolicyId=" + event.renewalPolicyId().trim());
        }
        if (event.renewalPolicyVersion() != null) {
            joiner.add("renewalPolicyVersion=" + event.renewalPolicyVersion());
        }
        if (event.renewalStartDate() != null) {
            joiner.add("renewalStartDate=" + event.renewalStartDate());
        }
        if (event.renewalEndDate() != null) {
            joiner.add("renewalEndDate=" + event.renewalEndDate());
        }
        return joiner.toString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String trimToNull(String value) {
        return hasText(value) ? value.trim() : null;
    }

    /**
     * Get deal by ID.
     */
    @Transactional(readOnly = true)
    public DealDto getById(Long id) {
        log.debug("Fetching deal by ID: {}", id);

        Deal deal = dealRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", id));

        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", id);
        }

        return dealMapper.toDto(deal);
    }

    /**
     * Get deal by UUID.
     */
    @Transactional(readOnly = true)
    public DealDto getByUuid(String uuid) {
        log.debug("Fetching deal by UUID: {}", uuid);

        Deal deal = dealRepository.findByUuid(uuid)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", uuid));

        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", uuid);
        }

        return dealMapper.toDto(deal);
    }

    /**
     * Update a deal.
     */
    public DealDto update(Long id, DealUpdateRequest request) {
        log.debug("Updating deal ID: {}", id);

        Deal deal = dealRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", id));

        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", id);
        }

        // ADR-032 D-03: once won or lost, the conversion frozen at close stays put.
        // A later edit must not look up a new rate, including when base fields are null
        // or were frozen against an older base currency.
        boolean closed = deal.getStage() == DealStage.WON || deal.getStage() == DealStage.LOST;
        if (request.getStage() != null && closed) {
            throw new BusinessException("Cannot update a deal that is already WON or LOST", "INVALID_STATE_TRANSITION");
        }
        if (closed && changesAmountOrCurrency(deal, request)) {
            throw new BusinessException(
                    "Cannot change amount or currency on a deal that is already WON or LOST",
                    "INVALID_STATE_TRANSITION");
        }

        BigDecimal previousAmount = deal.getAmount();
        String previousCurrency = deal.getCurrency();
        DealStage previousStage = deal.getStage();

        dealMapper.updateEntity(request, deal);
        if (!closed) {
            if (deal.getStage() == DealStage.WON && !hasAcceptedQuote(deal)) {
                throw new BusinessException(
                        "An opportunity cannot be won without an accepted quote",
                        "OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE");
            }
            if (deal.getStage() == DealStage.WON) {
                deal.markWon();
                currencyConverter.freeze(deal);
            } else if (deal.getStage() == DealStage.LOST) {
                // The update API historically accepts LOST without a reason; preserve that contract.
                deal.markLost(null);
                currencyConverter.freeze(deal);
            } else {
                if (deal.getStage() != previousStage) {
                    // H-CRM-039: probability is derived from the stage, as on Advance.
                    deal.updateProbabilityByStage();
                    deal.recalculateWeightedAmounts();
                }
                currencyConverter.freezeIfNeeded(deal, previousAmount, previousCurrency);
            }
        }

        // Update primary contact if provided
        if (request.getPrimaryContactId() != null) {
            Contact contact = contactRepository.findById(request.getPrimaryContactId())
                    .orElseThrow(() -> new ResourceNotFoundException("Contact", request.getPrimaryContactId()));
            deal.setPrimaryContact(contact);
        }

        // Update organization if provided
        if (request.getOrganizationId() != null) {
            Organization org = organizationRepository.findById(request.getOrganizationId())
                    .orElseThrow(() -> new ResourceNotFoundException("Organization", request.getOrganizationId()));
            deal.setOrganization(org);
        }

        Deal updated = dealRepository.save(deal);
        domainEvents.dealTransition(updated, previousStage);
        log.info("Updated deal ID: {}", updated.getId());

        return dealMapper.toDto(updated);
    }

    /**
     * Soft delete a deal.
     */
    public void delete(Long id) {
        log.debug("Deleting deal ID: {}", id);

        Deal deal = dealRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", id));

        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", id);
        }

        deal.softDelete();
        dealRepository.save(deal);

        log.info("Deleted deal ID: {}", id);
    }

    /**
     * List deals with optional filtering.
     */
    @Transactional(readOnly = true)
    public Page<DealDto> list(Pageable pageable, DealStage stage) {
        log.debug("Listing deals with stage: {}", stage);

        Page<Deal> deals;

        if (stage != null) {
            deals = dealRepository.findByStageAndDeletedFalse(stage, pageable);
        } else {
            deals = dealRepository.findAllByDeletedFalse(pageable);
        }

        return deals.map(dealMapper::toDto);
    }

    @Transactional(readOnly = true)
    public Page<DealDto> listByOrganization(Pageable pageable, DealStage stage, Long organizationId) {
        Page<Deal> deals = stage == null
                ? dealRepository.findByOrganization_IdAndDeletedFalse(organizationId, pageable)
                : dealRepository.findByOrganization_IdAndStageAndDeletedFalse(organizationId, stage, pageable);
        return deals.map(dealMapper::toDto);
    }

    /**
     * Search deals by name.
     */
    @Transactional(readOnly = true)
    public Page<DealDto> search(String query, Pageable pageable) {
        log.debug("Searching deals with query: {}", query);

        Page<Deal> deals = dealRepository.searchByName(query, pageable);
        return deals.map(dealMapper::toDto);
    }

    /**
     * Advance deal to next stage.
     */
    public DealDto advanceStage(Long id) {
        log.debug("Advancing stage for deal ID: {}", id);

        Deal deal = dealRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", id));

        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", id);
        }

        // Validate state transition
        if (deal.getStage() == DealStage.WON) {
            throw new BusinessException("Cannot advance a deal that is already WON", "INVALID_STATE_TRANSITION");
        }

        if (deal.getStage() == DealStage.LOST) {
            throw new BusinessException("Cannot advance a deal that is already LOST", "INVALID_STATE_TRANSITION");
        }

        if (deal.getStage() == DealStage.NEGOTIATION) {
            throw new BusinessException("Deal is at final stage. Use win or lose endpoint to close the deal", "INVALID_STATE_TRANSITION");
        }

        DealStage previousStage = deal.getStage();
        deal.advanceStage();
        Deal updated = dealRepository.save(deal);
        domainEvents.dealTransition(updated, previousStage);

        log.info("Advanced deal ID {} to stage {}", id, updated.getStage());
        return dealMapper.toDto(updated);
    }

    /**
     * Mark deal as won.
     *
     * <p>Requires an accepted quote already recorded on the deal (DRG-485 / BC-13-01). Quote acceptance records
     * that id and marks the deal won in {@code QuoteAcceptedDealProcessor}; this method does not take a quote id.
     */
    public DealDto win(Long id) {
        log.debug("Marking deal ID {} as won", id);

        Deal deal = dealRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", id));

        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", id);
        }

        // Validate state transition
        if (deal.getStage() == DealStage.WON) {
            throw new BusinessException("Deal is already marked as WON", "INVALID_STATE_TRANSITION");
        }

        if (deal.getStage() == DealStage.LOST) {
            throw new BusinessException("Cannot mark a lost deal as won", "INVALID_STATE_TRANSITION");
        }

        if (!hasAcceptedQuote(deal)) {
            throw new BusinessException(
                    "An opportunity cannot be won without an accepted quote",
                    "OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE");
        }

        DealStage previousStage = deal.getStage();
        deal.markWon();
        currencyConverter.freeze(deal);
        Deal updated = dealRepository.save(deal);
        domainEvents.dealTransition(updated, previousStage);

        log.info("Marked deal ID {} as won", id);
        return dealMapper.toDto(updated);
    }

    /**
     * Mark deal as lost.
     */
    public DealDto lose(Long id, DealLoseRequest request) {
        log.debug("Marking deal ID {} as lost with reason: {}", id, request.getReason());

        Deal deal = dealRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", id));

        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", id);
        }

        // Validate state transition
        if (deal.getStage() == DealStage.WON) {
            throw new BusinessException("Cannot mark a won deal as lost", "INVALID_STATE_TRANSITION");
        }

        if (deal.getStage() == DealStage.LOST) {
            throw new BusinessException("Deal is already marked as LOST", "INVALID_STATE_TRANSITION");
        }

        DealStage previousStage = deal.getStage();
        deal.markLost(request.getReason());
        currencyConverter.freeze(deal);
        Deal updated = dealRepository.save(deal);
        domainEvents.dealTransition(updated, previousStage);

        log.info("Marked deal ID {} as lost", id);
        return dealMapper.toDto(updated);
    }

    /**
     * Get pipeline summary statistics in the base currency (ADR-032 D-06).
     */
    @Transactional(readOnly = true)
    public List<PipelineSummaryDto> getPipelineSummary() {
        log.debug("Fetching pipeline summary");

        String baseCurrency = currencyConverter.baseCurrency();
        List<PipelineSummaryProjection> results = dealRepository.findPipelineSummary(baseCurrency);
        List<PipelineSummaryDto> summary = new ArrayList<>();

        for (PipelineSummaryProjection projection : results) {
            PipelineSummaryDto dto = PipelineSummaryDto.builder()
                    .stage(projection.getStage())
                    .count(projection.getCount())
                    .totalAmount(projection.getTotalAmount())
                    .weightedAmount(projection.getWeightedAmount())
                    .baseCurrency(baseCurrency)
                    .unconvertedCount(projection.getUnconvertedCount() != null ? projection.getUnconvertedCount() : 0L)
                    .build();
            summary.add(dto);
        }

        return summary;
    }

    private static boolean hasAcceptedQuote(Deal deal) {
        return deal.getAcceptedQuoteId() != null && !deal.getAcceptedQuoteId().isBlank();
    }

    /**
     * True when the request would replace the deal's amount or currency.
     * Null fields are omitted by the mapper and are not a change. An equal amount or a
     * case-only currency difference is not a change.
     */
    private static boolean changesAmountOrCurrency(Deal deal, DealUpdateRequest request) {
        if (request.getAmount() != null && !sameAmount(deal.getAmount(), request.getAmount())) {
            return true;
        }
        if (request.getCurrency() != null) {
            return !Objects.equals(
                    CurrencyCodes.normalize(deal.getCurrency()),
                    CurrencyCodes.normalize(request.getCurrency()));
        }
        return false;
    }

    private static boolean sameAmount(BigDecimal left, BigDecimal right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left.compareTo(right) == 0;
    }
}
