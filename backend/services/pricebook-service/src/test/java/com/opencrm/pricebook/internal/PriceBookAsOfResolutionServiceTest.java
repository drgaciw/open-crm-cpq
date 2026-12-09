package com.opencrm.pricebook.internal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricebook.PriceBook;
import com.opencrm.pricebook.PriceBookEntry;
import com.opencrm.pricebook.PriceBookEntryRepository;
import com.opencrm.pricebook.PriceBookRepository;
import com.opencrm.pricebook.PriceBookStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-539 PriceBookAsOfResolutionService unit tests")
class PriceBookAsOfResolutionServiceTest {

    private PriceBookRepository priceBookRepository;
    private PriceBookEntryRepository priceBookEntryRepository;
    private PriceBookAsOfResolutionService service;

    @BeforeEach
    void setUp() {
        priceBookRepository = mock(PriceBookRepository.class);
        priceBookEntryRepository = mock(PriceBookEntryRepository.class);
        service = new PriceBookAsOfResolutionService(priceBookRepository, priceBookEntryRepository);
    }

    @Test
    @DisplayName("resolves exact unique match on inclusive start and end boundaries")
    void resolvesInclusiveStartAndEndBoundaries() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 12, 31);
        PriceBook book = book(10L, "Default USD", null, "USD", true, start, end, 4);
        PriceBookEntry entry = entry(101L, book, "SKU-SAAS-PRO", "USD", "EACH",
                new BigDecimal("52.0000"), new BigDecimal("40.0000"), start, end);

        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(book));
        when(priceBookEntryRepository
                .findByPriceBookIdAndProductExternalIdAndCurrencyAndUnitOfMeasureAndDeletedFalse(
                        10L, "SKU-SAAS-PRO", "USD", "EACH"))
                .thenReturn(List.of(entry));

        ResolveAsOfResponse onStart = service.resolveAsOf(
                new ResolveAsOfRequest(start, "SKU-SAAS-PRO", "usd", null, null, null));
        assertThat(onStart.priceBookId()).isEqualTo(10L);
        assertThat(onStart.priceBookVersionId()).isEqualTo("pb-10-v4");
        assertThat(onStart.entryId()).isEqualTo(101L);
        assertThat(onStart.currency()).isEqualTo("USD");
        assertThat(onStart.unitOfMeasure()).isEqualTo("EACH");
        assertThat(onStart.effectiveDate()).isEqualTo(start);
        assertThat(onStart.listPrice()).isEqualByComparingTo("52.0000");
        assertThat(onStart.floorPrice()).isEqualByComparingTo("40.0000");
        assertThat(onStart.region()).isNull();
        assertThat(onStart.status()).isEqualTo(PriceBookAsOfResolutionService.ACTIVE_STATUS);

        ResolveAsOfResponse onEnd = service.resolveAsOf(
                new ResolveAsOfRequest(end, "SKU-SAAS-PRO", "USD", null, "EACH", null));
        assertThat(onEnd.effectiveDate()).isEqualTo(end);
        assertThat(onEnd.listPrice()).isEqualByComparingTo("52.0000");
    }

    @Test
    @DisplayName("fails closed with 422 UNRESOLVED_BASIS when zero entries match effectiveDate")
    void zeroMatchesFailsClosed() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 12, 31);
        PriceBook book = book(10L, "Default USD", null, "USD", true, start, end, 1);
        PriceBookEntry expiredEntry = entry(101L, book, "SKU-SAAS-PRO", "USD", "EACH",
                new BigDecimal("52.0000"), null, start, LocalDate.of(2026, 6, 30));

        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(book));
        when(priceBookEntryRepository
                .findByPriceBookIdAndProductExternalIdAndCurrencyAndUnitOfMeasureAndDeletedFalse(
                        10L, "SKU-SAAS-PRO", "USD", "EACH"))
                .thenReturn(List.of(expiredEntry));

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(LocalDate.of(2026, 7, 1), "SKU-SAAS-PRO", "USD", null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS);
                });
    }

    @Test
    @DisplayName("fails closed with 422 UNRESOLVED_BASIS when more than one entry is effective on effectiveDate")
    void ambiguousMatchesFailClosed() {
        LocalDate asOf = LocalDate.of(2026, 6, 15);
        PriceBook book = book(10L, "Default USD", null, "USD", true,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 2);
        PriceBookEntry first = entry(101L, book, "SKU-SAAS-PRO", "USD", "EACH",
                new BigDecimal("50.0000"), null, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        PriceBookEntry second = entry(102L, book, "SKU-SAAS-PRO", "USD", "EACH",
                new BigDecimal("55.0000"), null, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31));

        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(book));
        when(priceBookEntryRepository
                .findByPriceBookIdAndProductExternalIdAndCurrencyAndUnitOfMeasureAndDeletedFalse(
                        10L, "SKU-SAAS-PRO", "USD", "EACH"))
                .thenReturn(List.of(first, second));

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(asOf, "SKU-SAAS-PRO", "USD", null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS);
                    assertThat(be.getMessage()).contains("Ambiguous");
                });
    }

    @Test
    @DisplayName("fails closed with 422 UNRESOLVED_BASIS on currency mismatch against price book")
    void currencyMismatchFailsClosed() {
        PriceBook book = book(10L, "Default USD", null, "USD", true,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 1);
        when(priceBookRepository.findByIsDefaultTrueAndDeletedFalse()).thenReturn(Optional.of(book));

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(LocalDate.of(2026, 6, 15), "SKU-SAAS-PRO", "EUR", null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS);
                });
    }

    @Test
    @DisplayName("strict region match has ZERO fallthrough to default price book when regional book is absent or inactive")
    void regionMissingHasZeroFallthroughToDefaultBook() {
        when(priceBookRepository.findByRegionAndDeletedFalse("APAC")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(LocalDate.of(2026, 6, 15), "SKU-SAAS-PRO", "USD", "APAC", null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS);
                });

        verify(priceBookRepository, never()).findByIsDefaultTrueAndDeletedFalse();

        // Regional book exists but expired before effectiveDate -> still fails closed with ZERO fallthrough
        PriceBook expiredEmea = book(20L, "EMEA 2025", "EMEA", "EUR", false,
                LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31), 1);
        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(expiredEmea));

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(LocalDate.of(2026, 6, 15), "SKU-SAAS-PRO", "EUR", "EMEA", null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS));

        verify(priceBookRepository, never()).findByIsDefaultTrueAndDeletedFalse();
    }

    @Test
    @DisplayName("resolves explicit priceBookId cleanly and rejects null effectiveDate")
    void explicitPriceBookIdAndNullEffectiveDate() {
        PriceBook book = book(77L, "Enterprise", "NA", "USD", false,
                LocalDate.of(2026, 1, 1), null, 3);
        PriceBookEntry entry = entry(777L, book, "SKU-ENT", "USD", "SEAT",
                new BigDecimal("120.0000"), new BigDecimal("95.0000"),
                LocalDate.of(2026, 1, 1), null);

        when(priceBookRepository.findByIdAndDeletedFalse(77L)).thenReturn(Optional.of(book));
        when(priceBookEntryRepository
                .findByPriceBookIdAndProductExternalIdAndCurrencyAndUnitOfMeasureAndDeletedFalse(
                        77L, "SKU-ENT", "USD", "SEAT"))
                .thenReturn(List.of(entry));

        ResolveAsOfResponse resp = service.resolveAsOf(
                new ResolveAsOfRequest(LocalDate.of(2026, 11, 1), "SKU-ENT", "USD", "NA", "SEAT", 77L));
        assertThat(resp.priceBookId()).isEqualTo(77L);
        assertThat(resp.priceBookVersionId()).isEqualTo("pb-77-v3");
        assertThat(resp.listPrice()).isEqualByComparingTo("120.0000");
        assertThat(resp.region()).isEqualTo("NA");
        assertThat(resp.status()).isEqualTo(PriceBookAsOfResolutionService.ACTIVE_STATUS);

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(null, "SKU-ENT", "USD", null, "SEAT", 77L)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS));
    }

    @Test
    @DisplayName("DRG-1020: fails closed with 422 UNRESOLVED_BASIS when price book is DRAFT (not published/active)")
    void draftPriceBookFailsClosed() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 12, 31);
        PriceBook draftBook = book(30L, "Draft EMEA", "EMEA", "EUR", false, start, end, 1, PriceBookStatus.DRAFT);

        when(priceBookRepository.findByRegionAndDeletedFalse("EMEA")).thenReturn(Optional.of(draftBook));

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(LocalDate.of(2026, 6, 15), "SKU-SAAS-PRO", "EUR", "EMEA", null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS);
                    assertThat(be.getMessage()).containsIgnoringCase("published");
                });
    }

    @Test
    @DisplayName("DRG-1020: fails closed with 422 UNRESOLVED_BASIS when explicit priceBookId region mismatches requested region")
    void explicitPriceBookIdRegionMismatchFailsClosed() {
        PriceBook naBook = book(77L, "Enterprise NA", "NA", "USD", false,
                LocalDate.of(2026, 1, 1), null, 3, PriceBookStatus.PUBLISHED);
        when(priceBookRepository.findByIdAndDeletedFalse(77L)).thenReturn(Optional.of(naBook));

        assertThatThrownBy(() -> service.resolveAsOf(
                new ResolveAsOfRequest(LocalDate.of(2026, 11, 1), "SKU-ENT", "USD", "EMEA", "SEAT", 77L)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PriceBookAsOfResolutionService.UNRESOLVED_BASIS);
                    assertThat(be.getMessage()).containsIgnoringCase("region");
                });
    }

    private static PriceBook book(Long id, String name, String region, String currency, boolean isDefault,
                                  LocalDate start, LocalDate end, int versionNumber) {
        return book(id, name, region, currency, isDefault, start, end, versionNumber, PriceBookStatus.PUBLISHED);
    }

    private static PriceBook book(Long id, String name, String region, String currency, boolean isDefault,
                                  LocalDate start, LocalDate end, int versionNumber, PriceBookStatus status) {
        PriceBook b = PriceBook.builder()
                .name(name)
                .region(region)
                .currency(currency)
                .isDefault(isDefault)
                .effectiveDate(start)
                .expirationDate(end)
                .versionNumber(versionNumber)
                .status(status)
                .build();
        b.setId(id);
        return b;
    }

    private static PriceBookEntry entry(Long id, PriceBook book, String sku, String currency, String uom,
                                        BigDecimal listPrice, BigDecimal floorPrice,
                                        LocalDate start, LocalDate end) {
        PriceBookEntry e = PriceBookEntry.builder()
                .priceBook(book)
                .productExternalId(sku)
                .currency(currency)
                .unitOfMeasure(uom)
                .listPrice(listPrice)
                .floorPrice(floorPrice)
                .effectiveStartDate(start)
                .effectiveEndDate(end)
                .build();
        e.setId(id);
        return e;
    }
}
