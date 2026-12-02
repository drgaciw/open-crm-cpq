package com.opencrm.pricing.contracted;

import java.time.LocalDate;
import java.util.Optional;

/** GetContractedPrice by date (DRG-436). Empty when the account has no price for the SKU in that currency then. */
public interface ContractedPriceLookup {

    Optional<ContractedPriceDto> find(String customerExternalId, String productExternalId, String currency,
                                      LocalDate asOf);
}
