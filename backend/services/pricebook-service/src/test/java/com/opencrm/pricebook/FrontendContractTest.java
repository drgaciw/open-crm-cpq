package com.opencrm.pricebook;

import com.opencrm.security.test.FrontendContracts;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        FrontendContracts.verify("pricebook-service",
                PriceBookDto.builder().id(8L).costBookId(12L).versionNumber(3).publishedAt(Instant.EPOCH)
                        .status(PriceBookStatus.PUBLISHED).build(),
                PriceBookEntryDto.builder().id(9L).priceBookId(8L).unitOfMeasure("seat")
                        .listPrice(new BigDecimal("99.125")).effectiveStartDate(LocalDate.of(2026, 1, 1))
                        .effectiveEndDate(LocalDate.of(2026, 12, 31)).build());
    }
}
