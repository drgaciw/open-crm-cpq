package com.opencrm.quote.lineitem;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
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
import java.util.Set;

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
    @PersistenceContext private EntityManager entityManager;

    /** Every line write participates in the quote version used by atomic ramp extension. */
    private void advanceQuoteVersion(Quote quote) {
        entityManager.lock(quote, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    }

    private static final Set<QuoteStatus> EDITABLE_STATUSES = Set.of(QuoteStatus.DRAFT, QuoteStatus.REJECTED);

    public QuoteLineItemDto addLineItem(Long quoteId, LineItemCreateRequest request) {
        log.debug("Adding line item to quote ID: {}", quoteId);

        Quote quote = quoteRepository.findByIdAndDeletedFalse(quoteId)
                .orElseThrow(() -> new ResourceNotFoundException("Quote", quoteId));

        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status", "QUOTE_NOT_EDITABLE");
        }

        RampScheduleAttacher.PreparedRampSchedule prepared = rampScheduleAttacher.prepare(quote, request);
        advanceQuoteVersion(quote);
        String previousAuthoring = authoringFingerprint(quote);

        QuoteLineItem item = QuoteLineItem.builder()
                .quote(quote)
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
        log.info("Added line item {} to quote {}", saved.getId(), quote.getQuoteNumber());

        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public List<QuoteLineItemDto> getLineItems(Long quoteId) {
        return lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quoteId)
                .stream().map(this::toDto).toList();
    }

    public void removeLineItem(Long quoteId, Long lineItemId) {
        Quote quote = quoteRepository.findByIdAndDeletedFalse(quoteId)
                .orElseThrow(() -> new ResourceNotFoundException("Quote", quoteId));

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

        // Tenant comes from the caller token (QuoteTenantResolver), never from the body or the path.
        Quote quote = quoteRepository.findByIdAndTenantIdAndDeletedFalse(quoteId, QuoteTenantResolver.currentTenantId())
                .orElseThrow(() -> new ResourceNotFoundException("Quote", quoteId));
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
        selectedLines.forEach(QuoteLineItem::softDelete);
        rampScheduleGuard.invalidateOnEdit(quote, previousAuthoring);
        // Mark the aggregate changed even when deleting zero-priced lines leaves its totals unchanged.
        quote.setUpdatedAt(Instant.now());
        recalculateQuoteTotals(quote);
        log.info("Removed {} line items from quote {}", selectedLines.size(), quote.getQuoteNumber());
    }

    public QuoteLineItemDto updateLineItem(Long quoteId, Long lineItemId, LineItemCreateRequest request) {
        Quote quote = quoteRepository.findByIdAndDeletedFalse(quoteId)
                .orElseThrow(() -> new ResourceNotFoundException("Quote", quoteId));

        if (!canEdit(quote)) {
            throw new BusinessException("Cannot modify line items in " + quote.getStatus() + " status", "QUOTE_NOT_EDITABLE");
        }

        QuoteLineItem item = lineItemRepository.findByIdAndDeletedFalse(lineItemId)
                .orElseThrow(() -> new ResourceNotFoundException("QuoteLineItem", lineItemId));

        if (!item.getQuote().getId().equals(quoteId)) {
            throw new BusinessException("Line item " + lineItemId + " does not belong to quote " + quoteId, "LINE_ITEM_QUOTE_MISMATCH");
        }

        RampScheduleAttacher.PreparedRampSchedule prepared = rampScheduleAttacher.prepare(quote, request);
        advanceQuoteVersion(quote);
        String previousAuthoring = authoringFingerprint(quote);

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
        if (!unchangedBoundAuthoring) {
            item.setUnitPrice(request.getListPrice());
            item.setNetPrice(request.getListPrice());
            item.setExtendedAmount(request.getListPrice().multiply(BigDecimal.valueOf(request.getQuantity())));
            item.setPricingWaterfallJson(null);
        }

        QuoteLineItem saved = lineItemRepository.save(item);
        if (!unchangedBoundAuthoring) {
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
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalDiscount = items.stream()
                .map(i -> i.getDiscountAmount() != null ? i.getDiscountAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        quote.setSubtotal(subtotal);
        quote.setTotalDiscount(totalDiscount);
        quote.setTotalAmount(subtotal.subtract(totalDiscount));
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
        Quote quote = quoteRepository.findByIdAndDeletedFalse(quoteId)
                .orElseThrow(() -> new ResourceNotFoundException("Quote", quoteId));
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
        return EDITABLE_STATUSES.contains(quote.getStatus()) || (quote.getStatus() == QuoteStatus.PENDING_APPROVAL
                && com.opencrm.quote.ramp.RampPricingSnapshot.fingerprint(quote) != null);
    }

    private String authoringFingerprint(Quote quote) {
        return com.opencrm.quote.ramp.RampPricingSnapshot.authoringFingerprint(quote,
                lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quote.getId()));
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
                .pricingExplanationCode(item.getPricingExplanationCode())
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
