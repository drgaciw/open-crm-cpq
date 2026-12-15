package com.opencrm.pricebook.internal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricebook.PriceBook;
import com.opencrm.pricebook.PriceBookEntry;
import com.opencrm.pricebook.PriceBookEntryRepository;
import com.opencrm.pricebook.PriceBookRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PriceBookInternalResolutionService {

    /**
     * DRG-431 PR review follow-up (Codex P1). {@code resolveBatch}'s request/response contract carries
     * neither a currency nor a unit of measure per product — confirmed by checking its only real caller,
     * {@code pricing-service}'s {@code PricingExecutionService} via {@code RestPriceBookResolutionClient}:
     * {@code PricingLineRequest} has no currency or unit-of-measure field at all today, so no caller can
     * ask for a specific one. Entries default to this unit unless explicitly overridden
     * ({@code PriceBookService#normalizeEntryCreateRequest}, and the V10 migration backfilled it onto
     * every pre-existing row), so it is what every current caller implicitly means.
     */
    private static final String DEFAULT_UNIT_OF_MEASURE = "EACH";

    private final PriceBookRepository priceBookRepository;
    private final PriceBookEntryRepository priceBookEntryRepository;

    @Transactional(readOnly = true)
    public ResolveBatchResponse resolveBatch(String region, List<String> productExternalIds) {
        LocalDate today = LocalDate.now();
        PriceBook priceBook = findPriceBook(region, today);
        Map<String, ProductEntryResolveDto> entries = new LinkedHashMap<>();
        if (productExternalIds == null || productExternalIds.isEmpty()) {
            return ResolveBatchResponse.builder()
                    .priceBookId(priceBook.getId())
                    .priceBookCurrency(priceBook.getCurrency())
                    .entries(entries)
                    .build();
        }
        Map<String, PriceBookEntry> entryByProductId = effectiveEntries(priceBook, productExternalIds, today);
        // DRG-1028. Preserve the selected book and every regional match. Only a published
        // regional book can fill gaps from a published default in its own currency.
        if (region != null && region.equals(priceBook.getRegion()) && priceBook.isPublished()
                && !Boolean.TRUE.equals(priceBook.getIsDefault()) && priceBook.getCurrency() != null) {
            List<String> missing = productExternalIds.stream().distinct()
                    .filter(id -> !entryByProductId.containsKey(id)).toList();
            if (!missing.isEmpty()) {
                priceBookRepository.findByIsDefaultTrueAndDeletedFalse()
                        .filter(PriceBook::isPublished)
                        .filter(book -> isEffective(book, today))
                        .filter(book -> priceBook.getCurrency().equals(book.getCurrency()))
                        .ifPresent(book -> effectiveEntries(book, missing, today).forEach(entryByProductId::putIfAbsent));
            }
        }
        for (String productExternalId : productExternalIds) {
            PriceBookEntry e = entryByProductId.get(productExternalId);
            if (e != null) {
                entries.put(productExternalId, ProductEntryResolveDto.builder()
                        .entryMatched(true)
                        .listPrice(e.getListPrice())
                        .floorPrice(e.getFloorPrice())
                        .currency(e.getCurrency())
                        .build());
            } else {
                entries.put(productExternalId, ProductEntryResolveDto.builder()
                        .entryMatched(false)
                        .currency(priceBook.getCurrency())
                        .build());
            }
        }
        return ResolveBatchResponse.builder()
                .priceBookId(priceBook.getId())
                .priceBookCurrency(priceBook.getCurrency())
                .entries(entries)
                .build();
    }

    /** One IN query per book, regardless of batch size. */
    private Map<String, PriceBookEntry> effectiveEntries(PriceBook book, List<String> ids, LocalDate asOf) {
        Map<String, PriceBookEntry> matches = new LinkedHashMap<>();
        priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(book.getId(), ids)
                .stream()
                .collect(Collectors.groupingBy(PriceBookEntry::getProductExternalId))
                .forEach((id, candidates) -> {
                    PriceBookEntry best = bestEffectiveEntry(candidates, asOf, book.getCurrency());
                    if (best != null) {
                        matches.put(id, best);
                    }
                });
        return matches;
    }

    /**
     * DRG-431 / Codex P1 follow-up: among a SKU's candidate entries, the one in {@code defaultCurrency}
     * and {@link #DEFAULT_UNIT_OF_MEASURE} whose EffectiveDateRange covers {@code asOfDate}.
     *
     * <p>A SKU can legitimately have other entries this book's write path does not reject — e.g. an EACH
     * and a CASE entry both effective today — because the V11 exclusion constraint keys on
     * {@code (price_book_id, product_external_id, currency, unit_of_measure)}: two entries differing in
     * currency or unit of measure do not overlap under that constraint, by design, and are expected to
     * coexist. Filtering to one specific currency and unit of measure first is what makes "at most one
     * candidate should ever match" true within that filtered set; without it, this method would compare
     * entries across different units by start date alone, which is not a meaningful comparison (a method
     * this review caught doing exactly that).
     */
    private PriceBookEntry bestEffectiveEntry(List<PriceBookEntry> candidates, LocalDate asOfDate,
                                               String defaultCurrency) {
        return candidates.stream()
                .filter(entry -> DEFAULT_UNIT_OF_MEASURE.equals(entry.getUnitOfMeasure()))
                .filter(entry -> defaultCurrency == null || defaultCurrency.equals(entry.getCurrency()))
                .filter(entry -> entry.isEffectiveOn(asOfDate))
                .max(Comparator.comparing((PriceBookEntry priceBookEntry) -> priceBookEntry.getEffectiveStartDate(),
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(null);
    }

    private PriceBook findPriceBook(String region, LocalDate today) {
        if (region != null) {
            Optional<PriceBook> regionalBook = priceBookRepository.findByRegionAndDeletedFalse(region);
            if (regionalBook.filter(book -> isEffective(book, today)).isPresent()) {
                return regionalBook.get();
            }
        }
        return priceBookRepository.findByIsDefaultTrueAndDeletedFalse()
                .filter(book -> isEffective(book, today))
                .orElseThrow(() -> new BusinessException("No price book found", "NO_PRICE_BOOK"));
    }

    private boolean isEffective(PriceBook priceBook, LocalDate today) {
        LocalDate effectiveDate = priceBook.getEffectiveDate();
        LocalDate expirationDate = priceBook.getExpirationDate();
        return (effectiveDate == null || !effectiveDate.isAfter(today))
                && (expirationDate == null || !expirationDate.isBefore(today));
    }
}
