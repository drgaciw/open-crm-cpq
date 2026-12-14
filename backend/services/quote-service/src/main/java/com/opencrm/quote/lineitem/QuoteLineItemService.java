package com.opencrm.quote.lineitem;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuoteLineAddedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.approval.QuoteVisibility;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.RampPricingSnapshot;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleViews;
import lombok.RequiredArgsConstructor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class QuoteLineItemService {

    private final QuoteLineItemRepository lineItemRepository;
    private final QuoteRepository quoteRepository;
    private final RampScheduleAttacher rampScheduleAttacher;
    private final com.opencrm.quote.ramp.RampScheduleGuard rampScheduleGuard;
    private final QuoteTermExtensionAuditWriter termExtensionAudit;
    /** DRG-448. AddLine writes QuoteLineAdded here, in its own transaction. */
    private final OutboxEventPublisher outboxEventPublisher;
    @PersistenceContext private EntityManager entityManager;

    /** Every line write participates in the quote version used by atomic ramp extension. */
    private void advanceQuoteVersion(Quote quote) {
        entityManager.lock(quote, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    }

    private static final Set<QuoteStatus> EDITABLE_STATUSES = Set.of(QuoteStatus.DRAFT, QuoteStatus.REJECTED);

    /** DRG-428 ConfigurationHash: lowercase-hex SHA-256. Mirrors the request constraint for non-HTTP callers. */
    private static final Pattern CONFIGURATION_HASH = Pattern.compile("^[0-9a-f]{64}$");

    public QuoteLineItemDto addLineItem(Long quoteId, LineItemCreateRequest request) {
        log.debug("Adding line item to quote ID: {}", quoteId);

        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);

        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status", "QUOTE_NOT_EDITABLE");
        }
        requireWellFormedConfigurationHash(request.getConfigurationHash());

        RampScheduleAttacher.PreparedRampSchedule prepared = rampScheduleAttacher.prepare(quote, request);
        advanceQuoteVersion(quote);
        String previousAuthoring = authoringFingerprint(quote);
        // The quote row is locked above, so concurrent AddLines on this quote cannot draw the same number.
        int lineNumber = lineItemRepository.findMaxLineNumberIncludingRemoved(quoteId) + 1;

        QuoteLineItem item = QuoteLineItem.builder()
                .quote(quote)
                .lineNumber(lineNumber)
                .configurationHash(request.getConfigurationHash())
                .productExternalId(request.getProductExternalId())
                .productName(request.getProductName())
                .productType(request.getProductType())
                .lineItemType(request.getLineItemType())
                .quantity(request.getQuantity())
                .unitOfMeasure(request.getUnitOfMeasure())
                .listPrice(request.getListPrice())
                .unitPrice(request.getListPrice())
                .netPrice(request.getListPrice())
                .extendedAmount(request.getListPrice().multiply(BigDecimal.valueOf(request.getQuantity())))
                .billingFrequency(request.getBillingFrequency())
                .sortOrder(request.getSortOrder())
                .notes(request.getNotes())
                .sourceSubscriptionLineUuid(request.getSourceSubscriptionLineUuid())
                .hybridMigrationJson(com.opencrm.quote.ramp.RampPricingSnapshot.hybridJson(request.getHybridMigration()))
                .build();
        rampScheduleAttacher.attach(item, prepared);

        QuoteLineItem saved = lineItemRepository.save(item);
        rampScheduleGuard.invalidateOnEdit(quote, previousAuthoring);
        recalculateQuoteTotals(quote);
        publishLineAdded(quote, saved);
        log.info("Added line item {} (line {}) to quote {}", saved.getId(), saved.getLineNumber(),
                quote.getQuoteNumber());

        return toDto(saved);
    }

    /**
     * DRG-448 / BC-05-02. The single emission point of {@code QuoteLineAdded} (ADR-018 D9), in AddLine's transaction.
     * A revision copy (clone), renewal draft or continuation creates lines on a new quote without AddLine and does
     * not emit it. The tenant is the quote's stored one, never the caller's.
     */
    private void publishLineAdded(Quote quote, QuoteLineItem line) {
        String quoteId = quote.getId() != null ? quote.getId().toString() : quote.getUuid();
        QuoteLineAddedEvent event = QuoteLineAddedEvent.builder()
                .eventType(QuoteLineAddedEvent.EVENT_TYPE)
                .eventVersion(QuoteLineAddedEvent.EVENT_VERSION)
                .occurredAt(Instant.now())
                .quoteId(quoteId)
                .quoteUuid(quote.getUuid())
                .quoteNumber(quote.getQuoteNumber())
                .tenantId(quote.getTenantId())
                .lineItemId(line.getId() != null ? line.getId().toString() : null)
                .lineItemUuid(line.getUuid())
                .lineNumber(line.getLineNumber())
                .configurationHash(line.getConfigurationHash())
                .productExternalId(line.getProductExternalId())
                .quantity(line.getQuantity())
                .build();
        outboxEventPublisher.publish("Quote", quoteId, EventContractRegistry.QUOTE_LINE_ADDED_V1, event);
    }

    private static void requireWellFormedConfigurationHash(String configurationHash) {
        if (configurationHash != null && !CONFIGURATION_HASH.matcher(configurationHash).matches()) {
            throw new BusinessException("Configuration hash must be a lowercase-hex SHA-256 digest",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_CONFIGURATION_HASH");
        }
    }

    /**
     * DRG-448 / BC-05-02 GroupLines. Labels the selected active lines with one group, or ungroups them when the name
     * is blank. Grouping is presentation only: it changes no price, line number or order, so pricing is not
     * invalidated. It takes the same quote lock and version check as bulk removal.
     */
    public List<QuoteLineItemDto> groupLines(Long quoteId, GroupLinesRequest request) {
        var selectedIds = new HashSet<>(request.lineItemIds());
        if (selectedIds.size() != request.lineItemIds().size()) {
            throw new BusinessException("Line item selection contains duplicate IDs", "INVALID_LINE_ITEM_SELECTION");
        }

        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        entityManager.lock(quote, LockModeType.PESSIMISTIC_WRITE);
        if (!Objects.equals(request.expectedQuoteVersion(), quote.getVersion())) {
            throw new BusinessException("Quote changed; reload before editing", HttpStatus.CONFLICT,
                    "QUOTE_VERSION_CONFLICT");
        }
        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status",
                    "QUOTE_NOT_EDITABLE");
        }

        List<QuoteLineItem> currentLines =
                lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quoteId);
        List<QuoteLineItem> selectedLines =
                currentLines.stream().filter(line -> selectedIds.contains(line.getId())).toList();
        if (selectedLines.size() != selectedIds.size()) {
            throw new BusinessException("Every selected line must belong to the quote and still be active",
                    "LINE_ITEM_QUOTE_MISMATCH");
        }

        String groupName = request.groupName() == null || request.groupName().isBlank()
                ? null : request.groupName().strip();
        selectedLines.forEach(line -> line.setGroupName(groupName));
        // Every line write participates in the quote version, so other editors reload.
        quote.setUpdatedAt(Instant.now());
        log.info("Grouped {} line items of quote {} as {}", selectedLines.size(), quote.getQuoteNumber(), groupName);
        return currentLines.stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public List<QuoteLineItemDto> getLineItems(Long quoteId) {
        QuoteVisibility.requireVisibleWhenScoped(quoteRepository, quoteId);
        return lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quoteId)
                .stream().map(this::toDto).toList();
    }

    public void removeLineItem(Long quoteId, Long lineItemId) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);

        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status", "QUOTE_NOT_EDITABLE");
        }

        QuoteLineItem item = lineItemRepository.findByIdAndDeletedFalse(lineItemId)
                .orElseThrow(() -> new ResourceNotFoundException("QuoteLineItem", lineItemId));

        if (!item.getQuote().getId().equals(quoteId)) {
            throw new BusinessException("Line item " + lineItemId + " does not belong to quote " + quoteId, "LINE_ITEM_QUOTE_MISMATCH");
        }

        advanceQuoteVersion(quote);
        String previousAuthoring = authoringFingerprint(quote);
        item.softDelete();
        lineItemRepository.save(item);
        rampScheduleGuard.invalidateOnEdit(quote, previousAuthoring);
        recalculateQuoteTotals(quote);
        log.info("Removed line item {} from quote {}", lineItemId, quote.getQuoteNumber());
    }

    public void bulkRemoveLineItems(Long quoteId, BulkLineItemRemovalRequest request) {
        var selectedIds = new HashSet<>(request.lineItemIds());
        if (selectedIds.size() != request.lineItemIds().size()) {
            throw new BusinessException("Line item selection contains duplicate IDs", "INVALID_LINE_ITEM_SELECTION");
        }

        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        // All line writers synchronize on the quote. Take the same lock before selecting or changing lines.
        entityManager.lock(quote, LockModeType.PESSIMISTIC_WRITE);
        if (!request.expectedQuoteVersion().equals(quote.getVersion())) {
            throw new BusinessException("Quote changed; reload before editing", HttpStatus.CONFLICT,
                    "QUOTE_VERSION_CONFLICT");
        }
        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status",
                    "QUOTE_NOT_EDITABLE");
        }

        List<QuoteLineItem> currentLines =
                lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quoteId);
        List<QuoteLineItem> selectedLines =
                currentLines.stream().filter(line -> selectedIds.contains(line.getId())).toList();
        if (selectedLines.size() != selectedIds.size()) {
            throw new BusinessException("Every selected line must belong to the quote and still be active",
                    "LINE_ITEM_QUOTE_MISMATCH");
        }

        String previousAuthoring = RampPricingSnapshot.authoringFingerprint(quote, currentLines);
        selectedLines.forEach(quoteLineItem -> quoteLineItem.softDelete());
        rampScheduleGuard.invalidateOnEdit(quote, previousAuthoring);
        // Mark the aggregate changed even when deleting zero-priced lines leaves its totals unchanged.
        quote.setUpdatedAt(Instant.now());
        recalculateQuoteTotals(quote);
        log.info("Removed {} line items from quote {}", selectedLines.size(), quote.getQuoteNumber());
    }

    public QuoteLineItemDto updateLineItem(Long quoteId, Long lineItemId, LineItemCreateRequest request) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);

        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status", "QUOTE_NOT_EDITABLE");
        }

        QuoteLineItem item = lineItemRepository.findByIdAndDeletedFalse(lineItemId)
                .orElseThrow(() -> new ResourceNotFoundException("QuoteLineItem", lineItemId));

        if (!item.getQuote().getId().equals(quoteId)) {
            throw new BusinessException("Line item " + lineItemId + " does not belong to quote " + quoteId, "LINE_ITEM_QUOTE_MISMATCH");
        }
        // DRG-448 AC1: a line references exactly one configuration, chosen at AddLine. Omit or repeat it here.
        if (request.getConfigurationHash() != null
                && !request.getConfigurationHash().equals(item.getConfigurationHash())) {
            throw new BusinessException("A line's configuration cannot be changed; remove the line and add a new one",
                    HttpStatus.CONFLICT, "LINE_CONFIGURATION_IMMUTABLE");
        }

        RampScheduleAttacher.PreparedRampSchedule prepared = rampScheduleAttacher.prepare(quote, request);
        advanceQuoteVersion(quote);
        String previousAuthoring = authoringFingerprint(quote);
        String previousLineCommercial = lineCommercialKey(item);

        item.setProductExternalId(request.getProductExternalId());
        item.setProductName(request.getProductName());
        item.setProductType(request.getProductType());
        item.setLineItemType(request.getLineItemType());
        item.setQuantity(request.getQuantity());
        item.setUnitOfMeasure(request.getUnitOfMeasure());
        item.setListPrice(request.getListPrice());
        item.setBillingFrequency(request.getBillingFrequency());
        item.setSortOrder(request.getSortOrder());
        item.setNotes(request.getNotes());
        item.setSourceSubscriptionLineUuid(request.getSourceSubscriptionLineUuid());
        item.setHybridMigrationJson(com.opencrm.quote.ramp.RampPricingSnapshot.hybridJson(request.getHybridMigration()));
        rampScheduleAttacher.attach(item, prepared);

        boolean unchangedBoundAuthoring = com.opencrm.quote.ramp.RampPricingSnapshot.fingerprint(quote) != null
                && previousAuthoring.equals(authoringFingerprint(quote));
        boolean commercialChanged = !previousLineCommercial.equals(lineCommercialKey(item));
        if (!unchangedBoundAuthoring && commercialChanged) {
            item.setUnitPrice(request.getListPrice());
            item.setNetPrice(request.getListPrice());
            item.setExtendedAmount(request.getListPrice().multiply(BigDecimal.valueOf(request.getQuantity())));
            item.setPricingWaterfallJson(null);
            // DRG-449: the margin belonged to the replaced price; the next calculate derives it again.
            item.setMarginFraction(null);
        }

        QuoteLineItem saved = lineItemRepository.save(item);
        if (!unchangedBoundAuthoring && commercialChanged) {
            rampScheduleGuard.invalidateOnEdit(quote, previousAuthoring);
            recalculateQuoteTotals(quote);
        }
        log.info("Updated line item {} in quote {}", lineItemId, quote.getQuoteNumber());

        return toDto(saved);
    }

    private void recalculateQuoteTotals(Quote quote) {
        List<QuoteLineItem> items = lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quote.getId());

        BigDecimal subtotal = items.stream()
                .map(i -> i.getExtendedAmount() != null ? i.getExtendedAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, (left, right) -> left.add(right));

        BigDecimal totalDiscount = items.stream()
                .map(i -> i.getDiscountAmount() != null ? i.getDiscountAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, (left, right) -> left.add(right));

        quote.setSubtotal(subtotal);
        quote.setTotalDiscount(totalDiscount);
        quote.setTotalAmount(subtotal.subtract(totalDiscount));
        quote.setPriceStale(true);
        if (quote.getApprovalState() == ApprovalState.APPROVED) {
            quote.setApprovalState(ApprovalState.NONE);
            quote.setApprovalSubmissionId(null);
            quote.setApprovalSubmissionVersion(null);
        }
        if (items.stream().anyMatch(RampScheduleViews::hasSteps)
                || com.opencrm.quote.ramp.RampPricingSnapshot.fingerprint(quote) != null) {
            quote.setRampScheduleStale(true);
        } else {
            quote.setRampScheduleStale(false);
        }
        quoteRepository.save(quote);
    }

    /** Save only the selected schedule and quote term in the caller's transaction. */
    public Quote persistExtendedRamp(Long quoteId, Long lineItemId, int durationInMonths,
                                   Long expectedQuoteVersion, com.opencrm.quote.ramp.RampScheduleDto schedule) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status", "QUOTE_NOT_EDITABLE");
        }
        if (!java.util.Objects.equals(expectedQuoteVersion, quote.getVersion())) {
            throw new BusinessException("Quote changed; reload before extending the term",
                    org.springframework.http.HttpStatus.CONFLICT, "QUOTE_VERSION_CONFLICT");
        }
        QuoteLineItem item = lineItemRepository.findByIdAndDeletedFalse(lineItemId)
                .orElseThrow(() -> new ResourceNotFoundException("QuoteLineItem", lineItemId));
        if (!item.getQuote().getId().equals(quoteId)) {
            throw new BusinessException("Line item does not belong to quote", "LINE_ITEM_QUOTE_MISMATCH");
        }
        if (expectedQuoteVersion == null || durationInMonths < quote.getDurationInMonths()) {
            throw com.opencrm.quote.ramp.RampScheduleException.invalid(
                    List.of(com.opencrm.quote.ramp.RampReasons.TERM_MISMATCH));
        }
        // Validate against the proposed term before mutating any managed entity.
        var prepared = rampScheduleAttacher.prepare(Quote.builder().durationInMonths(durationInMonths).build(),
                LineItemCreateRequest.builder().schedule(schedule).quantity(item.getQuantity())
                        .billingFrequency(item.getBillingFrequency()).lineItemType(item.getLineItemType()).build());
        String previousAuthoring = authoringFingerprint(quote);
        int previousDurationInMonths = quote.getDurationInMonths();
        java.time.LocalDate previousEndDate = quote.getEndDate();
        try {
            // Lock and advance the root before touching any line row, including same-term catch-up.
            advanceQuoteVersion(quote);
            if (durationInMonths > quote.getDurationInMonths() && quote.getStartDate() != null) {
                quote.setEndDate(quote.getStartDate().plusMonths(durationInMonths).minusDays(1));
            }
            quote.setDurationInMonths(durationInMonths);
            rampScheduleAttacher.attach(item, prepared);
            item.setPricingWaterfallJson(null);
            lineItemRepository.save(item);
            // Invalidation reads can AUTO-flush dirty entities before the explicit flush.
            rampScheduleGuard.invalidateOnEdit(quote, previousAuthoring);
            // Every line is checked against the new term before calculate/submit can proceed.
            quote.setRampScheduleStale(true);
            quote.setPriceStale(true);
            Quote saved = quoteRepository.saveAndFlush(quote);
            // DRG-716 P04: one commercial decision row in this transaction, after the version check and flush.
            // A failed insert rolls the whole save back; a 409 loser never reaches this line.
            termExtensionAudit.record(saved, lineItemId, expectedQuoteVersion, previousDurationInMonths,
                    previousEndDate, item.getRampSteps().size());
            return saved;
        } catch (org.springframework.dao.OptimisticLockingFailureException | jakarta.persistence.OptimisticLockException conflict) {
            throw new BusinessException("Quote changed; reload before extending the term",
                    org.springframework.http.HttpStatus.CONFLICT, "QUOTE_VERSION_CONFLICT");
        }
    }

    private boolean canEdit(Quote quote) {
        // Seller edits carry list prices and can redefine group membership. Neither is a managed pool input.
        if (quote.getPoolVersion() != null) {
            throw new BusinessException("Pooled quote lines are server-managed", HttpStatus.CONFLICT, "QUOTE_NOT_EDITABLE");
        }
        return EDITABLE_STATUSES.contains(quote.getStatus()) || (quote.getStatus() == QuoteStatus.PENDING_APPROVAL
                && com.opencrm.quote.ramp.RampPricingSnapshot.fingerprint(quote) != null);
    }

    private String authoringFingerprint(Quote quote) {
        return com.opencrm.quote.ramp.RampPricingSnapshot.authoringFingerprint(quote,
                lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quote.getId()));
    }

    private static String lineCommercialKey(QuoteLineItem item) {
        StringBuilder sb = new StringBuilder(128);
        sb.append(Objects.toString(item.getProductExternalId(), "")).append('\u001f')
                .append(Objects.toString(item.getProductType(), "")).append('\u001f')
                .append(Objects.toString(item.getLineItemType(), "")).append('\u001f')
                .append(item.getQuantity()).append('\u001f')
                .append(Objects.toString(item.getUnitOfMeasure(), "")).append('\u001f')
                .append(item.getListPrice() == null ? "null" : item.getListPrice().stripTrailingZeros().toPlainString()).append('\u001f')
                .append(Objects.toString(item.getBillingFrequency(), "")).append('\u001f')
                .append(Objects.toString(item.getSourceSubscriptionLineUuid(), "")).append('\u001f')
                .append(Objects.toString(item.getHybridMigrationJson(), "")).append('\u001f');
        for (com.opencrm.quote.ramp.QuoteRampStep step : RampScheduleViews.activeSteps(item)) {
            sb.append(step.getSequence()).append(':')
                    .append(step.getStartMonth()).append(':')
                    .append(step.getMonths()).append(':')
                    .append(step.getQuantity()).append(':')
                    .append(Objects.toString(step.getPriceBasis(), "")).append(':')
                    .append(step.getUnitPrice() == null ? "null" : step.getUnitPrice().stripTrailingZeros().toPlainString()).append(':')
                    .append(step.getDiscountFraction() == null ? "null" : step.getDiscountFraction().stripTrailingZeros().toPlainString())
                    .append(';');
        }
        return sb.toString();
    }

    private QuoteLineItemDto toDto(QuoteLineItem item) {
        return QuoteLineItemDto.builder()
                .id(item.getId())
                .uuid(item.getUuid())
                .productExternalId(item.getProductExternalId())
                .productName(item.getProductName())
                .productType(item.getProductType())
                .lineItemType(item.getLineItemType())
                .quantity(item.getQuantity())
                .unitOfMeasure(item.getUnitOfMeasure())
                .listPrice(item.getListPrice())
                .unitPrice(item.getUnitPrice())
                .discountRate(item.getDiscountRate())
                .discountAmount(item.getDiscountAmount())
                .netPrice(item.getNetPrice())
                .extendedAmount(item.getExtendedAmount())
                .billingFrequency(item.getBillingFrequency())
                .sortOrder(item.getSortOrder())
                .lineNumber(item.getLineNumber())
                .configurationHash(item.getConfigurationHash())
                .groupName(item.getGroupName())
                .pricingExplanationCode(item.getPricingExplanationCode())
                .pricingRevision(com.opencrm.quote.quote.QuotePricingTrace.storedRevision(item))
                .pricingReason(com.opencrm.quote.quote.QuotePricingTrace.storedReason(item))
                .marginFraction(item.getMarginFraction())
                .notes(item.getNotes())
                .schedule(RampScheduleViews.toDto(item))
                .pricedPeriods(com.opencrm.quote.ramp.RampPricingSnapshot.pricedPeriods(item))
                .sourceSubscriptionLineUuid(item.getSourceSubscriptionLineUuid())
                .hybridMigration(com.opencrm.quote.ramp.RampPricingSnapshot.hybridMigration(item))
                .initialProration(com.opencrm.quote.ramp.RampPricingSnapshot.initialProration(item))
                .createdAt(item.getCreatedAt())
                .updatedAt(item.getUpdatedAt())
                .version(item.getVersion())
                .build();
    }
}
