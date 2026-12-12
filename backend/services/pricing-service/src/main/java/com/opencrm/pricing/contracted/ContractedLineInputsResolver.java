package com.opencrm.pricing.contracted;

import com.opencrm.pricing.procedure.LineInputs;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * Feeds the waterfall's CONTRACTED_PRICE stage (DRG-436): resolves the account's contracted price into
 * {@link LineInputs} before execution, so the stages themselves never look anything up.
 */
@Component
public class ContractedLineInputsResolver {

    private final ContractedPriceLookup lookup;

    public ContractedLineInputsResolver(ContractedPriceLookup lookup) {
        this.lookup = lookup;
    }

    /**
     * @param base     line inputs whose {@code listUnitPrice} is in {@code currency}
     * @param currency currency of the line
     * @param asOf     date the contracted price must be valid on
     * @return a copy of {@code base} carrying the contracted unit price, or {@code base} itself when there is none
     * @throws IllegalStateException if the lookup returns a record without a unit price or in another currency
     */
    public LineInputs resolve(LineInputs base, String customerExternalId, String currency, LocalDate asOf) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(base.productExternalId(), "productExternalId");
        Objects.requireNonNull(customerExternalId, "customerExternalId");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(asOf, "asOf");

        Optional<ContractedPriceDto> found =
                lookup.find(customerExternalId, base.productExternalId(), currency, asOf);
        if (found.isEmpty()) {
            return base;
        }
        ContractedPriceDto price = found.get();
        if (!currency.equalsIgnoreCase(price.currency())) {
            throw new IllegalStateException("Contracted price " + price.id() + " for product "
                    + base.productExternalId() + " is in " + price.currency() + ", but the line is in " + currency);
        }
        if (price.unitPrice() == null) {
            throw new IllegalStateException("Contracted price " + price.id() + " has no unit price");
        }
        return new LineInputs(base.productExternalId(), base.quantity(), base.listUnitPrice(), price.unitPrice(),
                base.volumeTiers(), base.adjustments(), base.unitCost(), base.guidance(),
                price.applicationMode(), price.allowedAdjustments());
    }
}
