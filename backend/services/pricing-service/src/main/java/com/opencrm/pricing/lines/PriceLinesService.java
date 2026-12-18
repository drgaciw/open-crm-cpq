package com.opencrm.pricing.lines;

import com.opencrm.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * PriceLines (DRG-433 / BC-03-03). Not transactional itself: a serialization conflict on the shared audit chain rolls
 * the whole pricing back, so it is safe to run again.
 */
@Service
@RequiredArgsConstructor
public class PriceLinesService {

    static final int ATTEMPTS = 3;

    private final PriceLinesTransaction transaction;

    public PriceLinesResponse priceLines(PriceLinesRequest request) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.price(request);
            } catch (ConcurrencyFailureException ex) {
                if (attempt >= ATTEMPTS) {
                    throw new BusinessException("Pricing conflicted with concurrent requests (" + ex.getClass().getSimpleName()
                            + "); retry", HttpStatus.CONFLICT, "PRICE_LINES_CONFLICT");
                }
            }
        }
    }
}
