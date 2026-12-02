package com.opencrm.pricing.lines;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.ResolvedPriceCheck;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.product.PricingProduct;
import org.springframework.http.HttpStatus;

import java.util.List;

/**
 * Pricing does not convert currencies, so every list price must already be in the requested one. It is run on the
 * sources execute resolved for this attempt, and picks between them the way execute does: the matched price book
 * entry, otherwise the catalog product. A product found in neither is left for execute to reject.
 */
public final class PriceLinesCurrencyCheck {

    private PriceLinesCurrencyCheck() {
    }

    static ResolvedPriceCheck requiring(String currency, List<String> productExternalIds) {
        return requiring(currency, productExternalIds, "PRICE_LINES_CURRENCY_MISMATCH");
    }

    /** The same check for another pricing operation, rejecting with its own error code. */
    public static ResolvedPriceCheck requiring(String currency, List<String> productExternalIds, String errorCode) {
        return (batch, catalog) -> {
            for (String id : productExternalIds) {
                ProductEntryResolveDto entry = batch.getEntries() == null ? null : batch.getEntries().get(id);
                PricingProduct product = catalog.get(id);
                String source;
                if (entry != null && entry.isEntryMatched() && entry.getListPrice() != null) {
                    source = entry.getCurrency() != null ? entry.getCurrency() : batch.getPriceBookCurrency();
                } else if (product != null) {
                    source = product.getCurrency();
                } else {
                    continue;
                }
                if (!currency.equalsIgnoreCase(source)) {
                    throw new BusinessException("List price for " + id + " is in " + source + ", not " + currency,
                            HttpStatus.UNPROCESSABLE_CONTENT, errorCode);
                }
            }
        };
    }
}
