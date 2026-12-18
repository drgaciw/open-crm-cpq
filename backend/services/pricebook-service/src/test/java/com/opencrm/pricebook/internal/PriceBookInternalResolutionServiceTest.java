package com.opencrm.pricebook.internal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricebook.PriceBook;
import com.opencrm.pricebook.PriceBookEntry;
import com.opencrm.pricebook.PriceBookEntryRepository;
import com.opencrm.pricebook.PriceBookRepository;
import com.opencrm.pricebook.PriceBookStatus;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PriceBookInternalResolutionServiceTest {

    @Mock
    private PriceBookRepository priceBookRepository;

    @Mock
    private PriceBookEntryRepository priceBookEntryRepository;

    @InjectMocks
    private PriceBookInternalResolutionService service;

    @Test
    void publishedRegionalEntryWinsAndOnlyMissingSkusUseThePublishedSameCurrencyDefault() {
        PriceBook regional = PriceBook.builder().id(42L).region("EMEA").currency("EUR")
                .status(PriceBookStatus.PUBLISHED).build();
        PriceBook global = PriceBook.builder().id(7L).isDefault(true).currency("EUR")
                .status(PriceBookStatus.PUBLISHED).build();
        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(regional));
        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(global));
        List<String> products = List.of("BOTH", "EXPIRED", "WRONG-CURRENCY", "WRONG-UNIT");
        when(priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(42L, products))
                .thenReturn(List.of(
                        PriceBookEntry.builder().priceBook(regional).productExternalId("BOTH").currency("EUR")
                                .listPrice(new BigDecimal("80")).floorPrice(new BigDecimal("65")).build(),
                        PriceBookEntry.builder().priceBook(regional).productExternalId("EXPIRED").currency("EUR")
                                .effectiveEndDate(LocalDate.now().minusDays(1)).listPrice(BigDecimal.ONE).build()));
        List<String> missing = products.subList(1, 4);
        when(priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(7L, missing))
                .thenReturn(List.of(
                        PriceBookEntry.builder().priceBook(global).productExternalId("EXPIRED").currency("EUR")
                                .listPrice(new BigDecimal("95")).floorPrice(new BigDecimal("70")).build(),
                        PriceBookEntry.builder().priceBook(global).productExternalId("WRONG-CURRENCY")
                                .currency("USD").listPrice(BigDecimal.ONE).build(),
                        PriceBookEntry.builder().priceBook(global).productExternalId("WRONG-UNIT")
                                .currency("EUR").unitOfMeasure("CASE").listPrice(BigDecimal.ONE).build()));

        ResolveBatchResponse response = service.resolveBatch("EMEA", products);

        assertThat(response.getPriceBookId()).isEqualTo(42L);
        assertThat(response.getEntries().get("BOTH").getListPrice()).isEqualByComparingTo("80");
        assertThat(response.getEntries().get("BOTH").getFloorPrice()).isEqualByComparingTo("65");
        assertThat(response.getEntries().get("EXPIRED").getListPrice()).isEqualByComparingTo("95");
        assertThat(response.getEntries().get("EXPIRED").getFloorPrice()).isEqualByComparingTo("70");
        assertThat(response.getEntries().get("WRONG-CURRENCY").isEntryMatched()).isFalse();
        assertThat(response.getEntries().get("WRONG-UNIT").isEntryMatched()).isFalse();
        verify(priceBookEntryRepository).findByPriceBookIdAndProductExternalIdInAndDeletedFalse(7L, missing);
    }

    @Test
    void missingRegionalEntryNeverUsesAnotherCurrencyOrAnUnpublishedOrExpiredDefault() {
        PriceBook regional = PriceBook.builder().id(42L).region("EMEA").currency("EUR")
                .status(PriceBookStatus.PUBLISHED).build();
        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(regional));
        for (PriceBook invalid : List.of(
                PriceBook.builder().id(7L).currency("USD").status(PriceBookStatus.PUBLISHED).build(),
                PriceBook.builder().id(7L).currency("EUR").status(PriceBookStatus.DRAFT).build(),
                PriceBook.builder().id(7L).currency("EUR").status(PriceBookStatus.PUBLISHED)
                        .expirationDate(LocalDate.now().minusDays(1)).build())) {
            when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(invalid));
            assertThat(service.resolveBatch("EMEA", List.of("SKU")).getEntries().get("SKU").isEntryMatched())
                    .isFalse();
        }
        verify(priceBookEntryRepository, never())
                .findByPriceBookIdAndProductExternalIdInAndDeletedFalse(eq(7L), anyCollection());
    }

    @Test
    void resolveBatchUsesOnlyEffectivePriceBook() {
        PriceBook priceBook = PriceBook.builder()
                .id(42L)
                .region("EMEA")
                .currency("EUR")
                .effectiveDate(LocalDate.now().minusDays(1))
                .expirationDate(LocalDate.now().plusDays(1))
                .build();
        PriceBookEntry entry = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("SKU-1")
                .listPrice(new BigDecimal("100.00"))
                .floorPrice(new BigDecimal("80.00"))
                .currency("EUR")
                .build();

        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(priceBook));
        when(priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(
                eq(42L), eq(List.of("SKU-1"))))
                .thenReturn(List.of(entry));

        ResolveBatchResponse response = service.resolveBatch("EMEA", List.of("SKU-1"));

        assertThat(response.getPriceBookId()).isEqualTo(42L);
        assertThat(response.getEntries().get("SKU-1").isEntryMatched()).isTrue();
        assertThat(response.getEntries().get("SKU-1").getListPrice()).isEqualByComparingTo("100.00");
        verify(priceBookEntryRepository, times(1))
                .findByPriceBookIdAndProductExternalIdInAndDeletedFalse(eq(42L), anyCollection());
        verify(priceBookEntryRepository, never())
                .findByPriceBookIdAndProductExternalIdAndDeletedFalse(anyLong(), anyString());
    }

    @Test
    void resolveBatchFetchesEntriesInSingleQueryForMultipleProducts() {
        PriceBook priceBook = PriceBook.builder()
                .id(7L)
                .region("NA")
                .currency("USD")
                .isDefault(true)
                .effectiveDate(LocalDate.now().minusDays(1))
                .build();
        PriceBookEntry matched = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("PROD-A")
                .listPrice(new BigDecimal("50.00"))
                .floorPrice(new BigDecimal("40.00"))
                .currency("USD")
                .build();
        List<String> productIds = List.of("PROD-A", "PROD-MISSING", "PROD-B");
        PriceBookEntry matchedB = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("PROD-B")
                .listPrice(new BigDecimal("75.00"))
                .floorPrice(new BigDecimal("60.00"))
                .currency("USD")
                .build();

        when(priceBookRepository.findByRegionAndDeletedFalse("NA")).thenReturn(Optional.of(priceBook));
        when(priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(
                eq(7L), eq(productIds)))
                .thenReturn(List.of(matched, matchedB));

        ResolveBatchResponse response = service.resolveBatch("NA", productIds);

        assertThat(response.getEntries()).hasSize(3);
        assertThat(response.getEntries().get("PROD-A").isEntryMatched()).isTrue();
        assertThat(response.getEntries().get("PROD-A").getListPrice()).isEqualByComparingTo("50.00");
        assertThat(response.getEntries().get("PROD-MISSING").isEntryMatched()).isFalse();
        assertThat(response.getEntries().get("PROD-MISSING").getCurrency()).isEqualTo("USD");
        assertThat(response.getEntries().get("PROD-B").isEntryMatched()).isTrue();
        assertThat(response.getEntries().get("PROD-B").getListPrice()).isEqualByComparingTo("75.00");

        // Proves batching: one IN query for N products, never the per-id finder.
        verify(priceBookEntryRepository, times(1))
                .findByPriceBookIdAndProductExternalIdInAndDeletedFalse(eq(7L), anyCollection());
        verify(priceBookEntryRepository, never())
                .findByPriceBookIdAndProductExternalIdAndDeletedFalse(anyLong(), anyString());
    }

    @Test
    void resolveBatchRejectsFutureDatedPriceBook() {
        PriceBook futureRegionalBook = PriceBook.builder()
                .id(42L)
                .region("EMEA")
                .currency("EUR")
                .effectiveDate(LocalDate.now().plusDays(1))
                .build();

        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(futureRegionalBook));
        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolveBatch("EMEA", List.of("SKU-1")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("No price book found");
    }

    @Test
    void resolveBatchPicksTheDateEffectiveEntryWhenASkuHasSeveralDatedVersions() {
        PriceBook priceBook = PriceBook.builder()
                .id(42L)
                .region("EMEA")
                .currency("EUR")
                .effectiveDate(LocalDate.now().minusDays(1))
                .build();
        PriceBookEntry past = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("SKU-1")
                .listPrice(new BigDecimal("90.00"))
                .currency("EUR")
                .effectiveStartDate(LocalDate.now().minusMonths(6))
                .effectiveEndDate(LocalDate.now().minusDays(1))
                .build();
        PriceBookEntry current = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("SKU-1")
                .listPrice(new BigDecimal("100.00"))
                .currency("EUR")
                .effectiveStartDate(LocalDate.now())
                .effectiveEndDate(null)
                .build();

        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(priceBook));
        when(priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(
                eq(42L), eq(List.of("SKU-1"))))
                .thenReturn(List.of(past, current));

        ResolveBatchResponse response = service.resolveBatch("EMEA", List.of("SKU-1"));

        assertThat(response.getEntries().get("SKU-1").isEntryMatched()).isTrue();
        assertThat(response.getEntries().get("SKU-1").getListPrice()).isEqualByComparingTo("100.00");
    }

    @Test
    void resolveBatchIgnoresAnEffectiveCaseEntryAndResolvesTheEachEntryForTheSameSku() {
        // Codex P1: the V11 exclusion constraint keys on (price_book_id, sku, currency, unit_of_measure),
        // so an EACH entry and a CASE entry for the same SKU are explicitly allowed to coexist and both be
        // effective today. resolveBatch has no caller-supplied unit, so it must resolve the default (EACH)
        // entry, not whichever started most recently regardless of unit — the CASE entry below starts
        // later, so a regression here would make this test fail by returning the CASE price (250.00).
        PriceBook priceBook = PriceBook.builder()
                .id(42L)
                .region("EMEA")
                .currency("EUR")
                .effectiveDate(LocalDate.now().minusDays(1))
                .build();
        PriceBookEntry eachEntry = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("SKU-1")
                .listPrice(new BigDecimal("100.00"))
                .currency("EUR")
                .unitOfMeasure("EACH")
                .effectiveStartDate(LocalDate.now().minusMonths(1))
                .build();
        PriceBookEntry caseEntry = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("SKU-1")
                .listPrice(new BigDecimal("250.00"))
                .currency("EUR")
                .unitOfMeasure("CASE")
                .effectiveStartDate(LocalDate.now()) // later start than eachEntry
                .build();

        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(priceBook));
        when(priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(
                eq(42L), eq(List.of("SKU-1"))))
                .thenReturn(List.of(eachEntry, caseEntry));

        ResolveBatchResponse response = service.resolveBatch("EMEA", List.of("SKU-1"));

        assertThat(response.getEntries().get("SKU-1").isEntryMatched()).isTrue();
        assertThat(response.getEntries().get("SKU-1").getListPrice()).isEqualByComparingTo("100.00");
    }

    @Test
    void resolveBatchIgnoresAnEffectiveEntryInAnotherCurrencyForTheSameSku() {
        // Same key shape, but currency differs instead of unit of measure — the book's own currency wins.
        PriceBook priceBook = PriceBook.builder()
                .id(42L)
                .region("EMEA")
                .currency("EUR")
                .effectiveDate(LocalDate.now().minusDays(1))
                .build();
        PriceBookEntry eurEntry = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("SKU-1")
                .listPrice(new BigDecimal("100.00"))
                .currency("EUR")
                .unitOfMeasure("EACH")
                .effectiveStartDate(LocalDate.now().minusMonths(1))
                .build();
        PriceBookEntry usdEntry = PriceBookEntry.builder()
                .priceBook(priceBook)
                .productExternalId("SKU-1")
                .listPrice(new BigDecimal("120.00"))
                .currency("USD")
                .unitOfMeasure("EACH")
                .effectiveStartDate(LocalDate.now()) // later start than eurEntry
                .build();

        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(priceBook));
        when(priceBookEntryRepository.findByPriceBookIdAndProductExternalIdInAndDeletedFalse(
                eq(42L), eq(List.of("SKU-1"))))
                .thenReturn(List.of(eurEntry, usdEntry));

        ResolveBatchResponse response = service.resolveBatch("EMEA", List.of("SKU-1"));

        assertThat(response.getEntries().get("SKU-1").isEntryMatched()).isTrue();
        assertThat(response.getEntries().get("SKU-1").getListPrice()).isEqualByComparingTo("100.00");
    }

    @Test
    void resolveBatchRejectsExpiredDefaultPriceBook() {
        PriceBook expiredDefault = PriceBook.builder()
                .id(1L)
                .isDefault(true)
                .effectiveDate(LocalDate.now().minusDays(10))
                .expirationDate(LocalDate.now().minusDays(1))
                .build();

        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(expiredDefault));

        assertThatThrownBy(() -> service.resolveBatch(null, List.of("SKU-1")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("No price book found");
    }

    /*
     * DRG-949 AC-1 / AC-2 (C03 red evidence). Live resolution should use only PUBLISHED books. These tests
     * encode the Proposed OQ-1 semantics (not yet owner-decided): a DRAFT regional book falls through to the
     * PUBLISHED default, as an out-of-date regional book does today; a DRAFT default book is NO_PRICE_BOOK
     * (fail closed rather than price a live quote from an unfinished edit).
     *
     * Disabled because the fix is blocked on OQ-2 / G04: the V10 migration backfilled PUBLISHED only where
     * effective_date IS NOT NULL AND effective_date <= CURRENT_DATE at migration time, so books with a NULL
     * effective date, books future-dated at V10 time, and books created after V10 but never published are
     * DRAFT yet resolve today. A PUBLISHED-only filter would stop pricing those. See
     * docs/plans/drg-949-live-price-book-published-only-brief.md.
     */
    private static final String DRG_949_HOLD = "DRG-949: blocked on OQ-2 / G04 data step (V10 backfill was partial)";

    @Test
    @Disabled(DRG_949_HOLD)
    void resolveBatchSkipsDraftRegionalBookAndFallsBackToPublishedDefault() {
        PriceBook draftRegionalBook = PriceBook.builder()
                .id(42L)
                .region("EMEA")
                .currency("EUR")
                .status(PriceBookStatus.DRAFT)
                .effectiveDate(LocalDate.now().minusDays(1))
                .build();
        PriceBook publishedDefault = PriceBook.builder()
                .id(7L)
                .currency("USD")
                .isDefault(true)
                .status(PriceBookStatus.PUBLISHED)
                .effectiveDate(LocalDate.now().minusDays(1))
                .build();

        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(draftRegionalBook));
        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(publishedDefault));

        ResolveBatchResponse response = service.resolveBatch("EMEA", List.of());

        assertThat(response.getPriceBookId()).isEqualTo(7L);
    }

    @Test
    @Disabled(DRG_949_HOLD)
    void resolveBatchRejectsDraftDefaultBook() {
        PriceBook draftDefault = PriceBook.builder()
                .id(7L)
                .currency("USD")
                .isDefault(true)
                .status(PriceBookStatus.DRAFT)
                .effectiveDate(LocalDate.now().minusDays(1))
                .build();

        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(draftDefault));

        assertThatThrownBy(() -> service.resolveBatch(null, List.of("SKU-1")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("No price book found");
    }
}
