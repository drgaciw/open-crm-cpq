package com.opencrm.pricing.currency;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * Effective-dated exchange rate: 1 unit of {@code fromCurrency} = {@code rate} units of
 * {@code toCurrency}. Both bounds are inclusive; null {@code effectiveTo} is open-ended.
 */
@Entity
@Table(name = "currency_rates", indexes = {
    @Index(name = "idx_currency_rate_pair_from", columnList = "from_currency,to_currency,effective_from")
})
@Getter
@Setter
@NoArgsConstructor
@SuperBuilder
public class CurrencyRate extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -8913943301205215874L;

    public static final int RATE_SCALE = 8;

    @Column(name = "from_currency", nullable = false, length = 3)
    private String fromCurrency;

    @Column(name = "to_currency", nullable = false, length = 3)
    private String toCurrency;

    @Column(name = "rate", nullable = false, precision = 19, scale = RATE_SCALE)
    private BigDecimal rate;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;
}
