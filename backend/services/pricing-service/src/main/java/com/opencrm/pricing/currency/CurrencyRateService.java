package com.opencrm.pricing.currency;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Currency;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manually entered, effective-dated currency rates (no external feed). The overlap check here is
 * a fast-fail; V12's gist exclusion constraint is the race-proof backstop.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class CurrencyRateService {

    /** Stand-in for an unbounded end date in overlap queries (the DB daterange handles null natively). */
    static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);

    private final CurrencyRateRepository repository;

    public CurrencyRateDto recordRate(CurrencyRateRequest request) {
        String from = normalize(request.getFromCurrency());
        String to = normalize(request.getToCurrency());
        if (from.equals(to)) {
            throw new BusinessException("From and to currency must differ", "CURRENCY_RATE_SAME_CURRENCY");
        }
        BigDecimal rate = request.getRate();
        if (rate == null || rate.signum() <= 0) {
            throw new BusinessException("Rate must be positive", "CURRENCY_RATE_NON_POSITIVE");
        }
        try {
            rate = rate.setScale(CurrencyRate.RATE_SCALE, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException ex) {
            throw new BusinessException(
                    "Rate supports at most " + CurrencyRate.RATE_SCALE + " decimal places",
                    "CURRENCY_RATE_SCALE");
        }
        LocalDate start = request.getEffectiveFrom();
        LocalDate end = request.getEffectiveTo();
        if (start == null) {
            throw new BusinessException("effectiveFrom is required", "CURRENCY_RATE_WINDOW_INVALID");
        }
        if (end != null && end.isBefore(start)) {
            throw new BusinessException("effectiveTo must not be before effectiveFrom",
                    "CURRENCY_RATE_WINDOW_INVALID");
        }
        if (!repository.findOverlapping(from, to, start, end == null ? OPEN_END : end, OPEN_END).isEmpty()) {
            throw new BusinessException("Effective window overlaps an existing rate for " + from + "/" + to,
                    HttpStatus.CONFLICT, "CURRENCY_RATE_OVERLAP");
        }
        CurrencyRate saved = repository.save(CurrencyRate.builder().fromCurrency(from).toCurrency(to)
                .rate(rate).effectiveFrom(start).effectiveTo(end).build());
        log.info("Recorded currency rate {}->{} id={}", from, to, saved.getId());
        return CurrencyRateDto.from(saved);
    }

    @Transactional(readOnly = true)
    public CurrencyRateDto getRate(String fromCurrency, String toCurrency, LocalDate asOf) {
        String from = normalize(fromCurrency);
        String to = normalize(toCurrency);
        if (asOf == null) {
            throw new BusinessException("asOf is required", "CURRENCY_RATE_ASOF_REQUIRED");
        }
        return repository.findEffectiveRate(from, to, asOf).map(CurrencyRateDto::from)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No currency rate for " + from + "/" + to + " as of " + asOf));
    }

    private static String normalize(String code) {
        try {
            return Currency.getInstance(code == null ? "" : code.trim().toUpperCase()).getCurrencyCode();
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("Unknown ISO 4217 currency code: " + code, "CURRENCY_RATE_UNKNOWN_CURRENCY");
        }
    }
}
