package com.opencrm.pricing.currency;

import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class CurrencyRateDto {
    private Long id;
    private String fromCurrency;
    private String toCurrency;
    private BigDecimal rate;
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    private Long version;

    static CurrencyRateDto from(CurrencyRate r) {
        return CurrencyRateDto.builder().id(r.getId()).fromCurrency(r.getFromCurrency())
                .toCurrency(r.getToCurrency()).rate(r.getRate()).effectiveFrom(r.getEffectiveFrom())
                .effectiveTo(r.getEffectiveTo()).version(r.getVersion()).build();
    }
}
