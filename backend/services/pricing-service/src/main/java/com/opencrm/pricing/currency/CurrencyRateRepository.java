package com.opencrm.pricing.currency;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface CurrencyRateRepository extends JpaRepository<CurrencyRate, Long> {

    /** Non-deleted rows for the pair whose inclusive window intersects [start, end]. */
    @Query("""
            select r from CurrencyRate r
            where r.fromCurrency = :from and r.toCurrency = :to and r.deleted = false
              and r.effectiveFrom <= :end
              and coalesce(r.effectiveTo, :maxDate) >= :start
            """)
    List<CurrencyRate> findOverlapping(@Param("from") String from, @Param("to") String to,
            @Param("start") LocalDate start, @Param("end") LocalDate end, @Param("maxDate") LocalDate maxDate);

    @Query("""
            select r from CurrencyRate r
            where r.fromCurrency = :from and r.toCurrency = :to and r.deleted = false
              and r.effectiveFrom <= :asOf
              and (r.effectiveTo is null or r.effectiveTo >= :asOf)
            order by r.effectiveFrom desc
            """)
    List<CurrencyRate> findEffective(@Param("from") String from, @Param("to") String to,
            @Param("asOf") LocalDate asOf);

    default Optional<CurrencyRate> findEffectiveRate(String from, String to, LocalDate asOf) {
        return findEffective(from, to, asOf).stream().findFirst();
    }
}
