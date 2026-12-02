package com.opencrm.pricing.contracted;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface ContractedPriceRepository extends JpaRepository<ContractedPrice, Long> {

    /** Every non-deleted price of one customer, product and currency. */
    @Query("""
            select p from ContractedPrice p
            where p.deleted = false
              and p.customerExternalId = :customer
              and p.productExternalId = :product
              and p.currencyCode = :currency
            """)
    List<ContractedPrice> findLiveByKey(@Param("customer") String customerExternalId,
                                        @Param("product") String productExternalId,
                                        @Param("currency") String currencyCode);

    /**
     * The price whose inclusive window contains {@code asOf}. The V17 exclusion constraint allows at most one live
     * row per customer, product, currency and date.
     */
    @Query("""
            select p from ContractedPrice p
            where p.deleted = false
              and p.customerExternalId = :customer
              and p.productExternalId = :product
              and p.currencyCode = :currency
              and p.validFrom <= :asOf
              and (p.validTo is null or p.validTo >= :asOf)
            """)
    Optional<ContractedPrice> findEffective(@Param("customer") String customerExternalId,
                                            @Param("product") String productExternalId,
                                            @Param("currency") String currencyCode,
                                            @Param("asOf") LocalDate asOf);
}
