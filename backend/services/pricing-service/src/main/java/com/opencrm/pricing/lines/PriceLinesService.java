package com.opencrm.pricing.lines;

import com.opencrm.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * PriceLines (DRG-433 / BC-03-03). Not transactional itself: the currency check runs first, and a serialization
 * conflict on the shared audit chain rolls the whole pricing back, so it is safe to run again.
 */
@Service
@RequiredArgsConstructor
public class PriceLinesService {

    static final int ATTEMPTS = 3;

    private final PriceLinesCurrencyCheck currencyCheck;
    private final PriceLinesTransaction transaction;

    public PriceLinesResponse priceLines(PriceLinesRequest request) {
        currencyCheck.requireSameCurrency(request.region(),
                request.lines().stream().map(PriceLinesRequest.Line::productExternalId).toList(),
                request.currency());
        ConcurrencyFailureException conflict = null;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            try {
                return transaction.price(request);
            } catch (ConcurrencyFailureException ex) {
                conflict = ex;
            }
        }
        throw new BusinessException("Pricing conflicted with concurrent requests (" + conflict.getClass().getSimpleName()
                + "); retry", HttpStatus.CONFLICT, "PRICE_LINES_CONFLICT");
    }
}
