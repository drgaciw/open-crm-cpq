package com.opencrm.pricebook.internal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricebook.PriceBook;
import com.opencrm.pricebook.PriceBookEntry;
import com.opencrm.pricebook.PriceBookEntryRepository;
import com.opencrm.pricebook.PriceBookRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * DRG-539 dedicated fail-closed as-of price book resolver.
 *
 * <p>Kept separate from {@link PriceBookInternalResolutionService} so existing {@code resolve-batch}
 * behavior stays 100% unchanged. Enforces explicit {@code effectiveDate}, exact region matching with
 * zero fallthrough to the default book, matching currency, inclusive date bounds, and HTTP 422
 * {@code UNRESOLVED_BASIS} on 0 or &gt;1 effective entries.</p>
 */
@Service
@RequiredArgsConstructor
public class PriceBookAsOfResolutionService {

    public static final String UNRESOLVED_BASIS = "UNRESOLVED_BASIS";
    public static final String DEFAULT_UNIT_OF_MEASURE = "EACH";
    public static final String ACTIVE_STATUS = "ACTIVE";

    private final PriceBookRepository priceBookRepository;
    private final PriceBookEntryRepository priceBookEntryRepository;

    @Transactional(readOnly = true)
    public ResolveAsOfResponse resolveAsOf(ResolveAsOfRequest request) {
        if (request == null || request.effectiveDate() == null) {
            throw unresolved("effectiveDate is required");
        }
        if (request.productExternalId() == null || request.productExternalId().isBlank()) {
            throw unresolved("productExternalId is required");
        }
        if (request.currency() == null || request.currency().isBlank()) {
            throw unresolved("currency is required");
        }

        LocalDate effectiveDate = request.effectiveDate();
        String sku = request.productExternalId().trim();
        String currency = request.currency().trim().toUpperCase(Locale.ROOT);
        String unitOfMeasure = (request.unitOfMeasure() == null || request.unitOfMeasure().isBlank())
                ? DEFAULT_UNIT_OF_MEASURE
                : request.unitOfMeasure().trim();
        String region = (request.region() == null || request.region().isBlank())
                ? null
                : request.region().trim();

        PriceBook book = resolveBookStrictly(request.priceBookId(), region);
        if (!isBookEffectiveOn(book, effectiveDate)) {
            throw unresolved("Price book is not effective on " + effectiveDate);
        }
        if (book.getCurrency() == null || !book.getCurrency().trim().equalsIgnoreCase(currency)) {
            throw unresolved("Price book currency does not match requested currency " + currency);
        }

        List<PriceBookEntry> candidates = priceBookEntryRepository
                .findByPriceBookIdAndProductExternalIdAndCurrencyAndUnitOfMeasureAndDeletedFalse(
                        book.getId(), sku, currency, unitOfMeasure);

        List<PriceBookEntry> matches = candidates.stream()
                .filter(entry -> !entry.isDeleted())
                .filter(entry -> entry.getCurrency() != null && entry.getCurrency().trim().equalsIgnoreCase(currency))
                .filter(entry -> unitOfMeasure.equals(entry.getUnitOfMeasure()))
                .filter(entry -> entry.isEffectiveOn(effectiveDate))
                .toList();

        if (matches.isEmpty()) {
            throw unresolved("No effective price book entry found");
        }
        if (matches.size() > 1) {
            throw unresolved("Ambiguous price book entries effective on date");
        }

        PriceBookEntry match = matches.get(0);
        int versionNumber = book.getVersionNumber() == null ? 1 : book.getVersionNumber();
        String versionId = "pb-" + book.getId() + "-v" + versionNumber;
        String resolvedRegion = (book.getRegion() == null || book.getRegion().isBlank())
                ? null
                : book.getRegion().trim();

        return new ResolveAsOfResponse(
                book.getId(),
                versionId,
                match.getId(),
                match.getProductExternalId(),
                currency,
                match.getUnitOfMeasure(),
                effectiveDate,
                match.getListPrice(),
                match.getFloorPrice(),
                resolvedRegion,
                ACTIVE_STATUS
        );
    }

    private PriceBook resolveBookStrictly(Long priceBookId, String region) {
        PriceBook book;
        if (priceBookId != null) {
            book = priceBookRepository.findByIdAndDeletedFalse(priceBookId)
                    .orElseThrow(() -> unresolved("Price book not found: " + priceBookId));
        } else if (region != null) {
            // Strict regional matching: ZERO fallthrough to default book when region is supplied.
            book = priceBookRepository.findByRegionAndDeletedFalse(region)
                    .orElseThrow(() -> unresolved("No price book found for region " + region));
        } else {
            book = priceBookRepository.findByIsDefaultTrueAndDeletedFalse()
                    .orElseThrow(() -> unresolved("No default price book found"));
        }
        if (!book.isPublished()) {
            throw unresolved("Price book is not published/active: " + book.getId());
        }
        if (region != null && (book.getRegion() == null || !book.getRegion().trim().equalsIgnoreCase(region))) {
            throw unresolved("Price book region does not match requested region " + region);
        }
        return book;
    }

    private static boolean isBookEffectiveOn(PriceBook book, LocalDate asOfDate) {
        LocalDate start = book.getEffectiveDate();
        LocalDate end = book.getExpirationDate();
        return (start == null || !start.isAfter(asOfDate))
                && (end == null || !end.isBefore(asOfDate));
    }

    private static BusinessException unresolved(String message) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, UNRESOLVED_BASIS);
    }
}
