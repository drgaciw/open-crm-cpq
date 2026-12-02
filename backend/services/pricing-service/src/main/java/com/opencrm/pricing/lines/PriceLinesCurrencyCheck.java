package com.opencrm.pricing.lines;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Pricing does not convert currencies, so every list price must already be in the requested one. The source is
 * chosen the way execute chooses it: the matched price book entry, otherwise the catalog product. A product found in
 * neither is left for execute to reject.
 */
@Component
@RequiredArgsConstructor
class PriceLinesCurrencyCheck {

    private final PriceBookResolutionClient priceBookResolutionClient;
    private final PricingProductRepository pricingProductRepository;

    void requireSameCurrency(String region, List<String> productExternalIds, String currency) {
        List<String> ids = productExternalIds.stream().distinct().toList();
        ResolveBatchResponse batch = priceBookResolutionClient.resolveBatch(region, ids);
        Map<String, PricingProduct> products = pricingProductRepository.findByExternalIdInAndDeletedFalse(
                        new java.util.HashSet<>(ids)).stream()
                .collect(Collectors.toMap(PricingProduct::getExternalId, Function.identity()));
        for (String id : ids) {
            ProductEntryResolveDto entry = batch.getEntries() == null ? null : batch.getEntries().get(id);
            String source;
            if (entry != null && entry.isEntryMatched() && entry.getListPrice() != null) {
                source = entry.getCurrency() != null ? entry.getCurrency() : batch.getPriceBookCurrency();
            } else if (products.containsKey(id)) {
                source = products.get(id).getCurrency();
            } else {
                continue;
            }
            if (!currency.equalsIgnoreCase(source)) {
                throw new BusinessException("List price for " + id + " is in " + source + ", not " + currency,
                        HttpStatus.UNPROCESSABLE_CONTENT, "PRICE_LINES_CURRENCY_MISMATCH");
            }
        }
    }
}
