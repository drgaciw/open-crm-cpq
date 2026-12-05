package com.opencrm.pricing.product;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Repository for PricingProduct entity.
 */
@Repository
public interface PricingProductRepository extends JpaRepository<PricingProduct, Long> {

    Optional<PricingProduct> findByIdAndDeletedFalse(Long id);

    Optional<PricingProduct> findByExternalIdAndDeletedFalse(String externalId);

    List<PricingProduct> findByExternalIdInAndDeletedFalse(Collection<String> externalIds);

    Page<PricingProduct> findByDeletedFalse(Pageable pageable);

    /**
     * DRG-530: sets the replicated catalog unit of measure of the product with this external id, unless the replica
     * already holds a unit as of the same or a later event time. One conditional UPDATE, so a re-delivered event is a
     * no-op and an older event delivered late cannot roll the unit back. Creates no row.
     *
     * @return rows updated: 0 when the replica does not hold the product or already has a newer unit
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update PricingProduct p set p.unitOfMeasure = :unit, p.unitOfMeasureAsOf = :asOf"
            + " where p.externalId = :externalId and (p.unitOfMeasureAsOf is null or p.unitOfMeasureAsOf < :asOf)")
    int replicateUnitOfMeasure(@Param("externalId") String externalId, @Param("unit") String unit,
                               @Param("asOf") Instant asOf);
}
