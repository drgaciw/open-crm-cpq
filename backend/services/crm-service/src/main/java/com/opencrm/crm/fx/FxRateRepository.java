package com.opencrm.crm.fx;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

public interface FxRateRepository extends JpaRepository<FxRateEntity, Long> {

    Optional<FxRateEntity> findFirstByFromCurrencyAndToCurrencyAndAsOfLessThanEqualOrderByAsOfDesc(
            String fromCurrency, String toCurrency, Instant asOf);
}
