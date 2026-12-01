package com.opencrm.pricing.currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CurrencyRateServiceTest {

    private static final LocalDate OPEN = CurrencyRateService.OPEN_END;

    @Mock
    private CurrencyRateRepository repository;
    @InjectMocks
    private CurrencyRateService service;

    private static CurrencyRateRequest req(String from, String to, String rate, String start, String end) {
        return CurrencyRateRequest.builder().fromCurrency(from).toCurrency(to).rate(new BigDecimal(rate))
                .effectiveFrom(LocalDate.parse(start)).effectiveTo(end == null ? null : LocalDate.parse(end)).build();
    }

    private void assertCode(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
        verify(repository, never()).save(any());
    }

    @Test
    void recordsRateNormalisingCodesAndScale() {
        when(repository.findOverlapping("USD", "EUR", LocalDate.parse("2026-01-01"), OPEN, OPEN)).thenReturn(List.of());
        when(repository.save(any(CurrencyRate.class))).thenAnswer(i -> i.getArgument(0));
        CurrencyRateDto dto = service.recordRate(req("usd", "eur", "0.9", "2026-01-01", null));
        assertThat(dto.getFromCurrency()).isEqualTo("USD");
        assertThat(dto.getToCurrency()).isEqualTo("EUR");
        assertThat(dto.getRate().scale()).isEqualTo(CurrencyRate.RATE_SCALE);
        assertThat(dto.getRate()).isEqualByComparingTo("0.9");
    }

    @Test
    void rejectsNonPositiveRate() {
        assertCode(() -> service.recordRate(req("USD", "EUR", "0", "2026-01-01", null)), "CURRENCY_RATE_NON_POSITIVE");
        assertCode(() -> service.recordRate(req("USD", "EUR", "-1.2", "2026-01-01", null)), "CURRENCY_RATE_NON_POSITIVE");
    }

    @Test
    void rejectsSameFromAndTo() {
        assertCode(() -> service.recordRate(req("USD", "usd", "1", "2026-01-01", null)), "CURRENCY_RATE_SAME_CURRENCY");
    }

    @Test
    void rejectsUnknownCurrency() {
        assertCode(() -> service.recordRate(req("USD", "ZZZ", "1", "2026-01-01", null)), "CURRENCY_RATE_UNKNOWN_CURRENCY");
    }

    @Test
    void rejectsExcessRateScale() {
        assertCode(() -> service.recordRate(req("USD", "EUR", "0.123456789", "2026-01-01", null)), "CURRENCY_RATE_SCALE");
    }

    @Test
    void rejectsInvertedWindow() {
        assertCode(() -> service.recordRate(req("USD", "EUR", "1", "2026-02-01", "2026-01-01")), "CURRENCY_RATE_WINDOW_INVALID");
    }

    @Test
    void rejectsOverlappingWindowForSamePair() {
        LocalDate start = LocalDate.parse("2026-01-01");
        LocalDate end = LocalDate.parse("2026-06-30");
        when(repository.findOverlapping("USD", "EUR", start, end, OPEN))
                .thenReturn(List.of(CurrencyRate.builder().fromCurrency("USD").toCurrency("EUR").build()));
        assertCode(() -> service.recordRate(req("USD", "EUR", "1.1", "2026-01-01", "2026-06-30")), "CURRENCY_RATE_OVERLAP");
    }

    @Test
    void adjacentWindowIsAllowed() {
        LocalDate start = LocalDate.parse("2026-07-01");
        when(repository.findOverlapping(eq("USD"), eq("EUR"), eq(start), eq(OPEN), eq(OPEN))).thenReturn(List.of());
        when(repository.save(any(CurrencyRate.class))).thenAnswer(i -> i.getArgument(0));
        assertThat(service.recordRate(req("USD", "EUR", "1.1", "2026-07-01", null)).getEffectiveFrom()).isEqualTo(start);
    }

    @Test
    void getRateResolvesByDate() {
        LocalDate asOf = LocalDate.parse("2026-03-15");
        CurrencyRate rate = CurrencyRate.builder().fromCurrency("USD").toCurrency("EUR")
                .rate(new BigDecimal("0.92000000")).effectiveFrom(LocalDate.parse("2026-01-01")).build();
        when(repository.findEffectiveRate("USD", "EUR", asOf)).thenReturn(Optional.of(rate));
        assertThat(service.getRate("usd", "EUR", asOf).getRate()).isEqualByComparingTo("0.92");
    }

    @Test
    void getRateNotFoundWhenNoWindowCoversDate() {
        LocalDate asOf = LocalDate.parse("2025-12-31");
        when(repository.findEffectiveRate("USD", "EUR", asOf)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getRate("USD", "EUR", asOf)).isInstanceOf(ResourceNotFoundException.class);
    }
}
