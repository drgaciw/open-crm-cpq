package com.opencrm.pricing.guidance;

import com.opencrm.pricing.customer.CustomerSegment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface GuidanceBandRepository extends JpaRepository<GuidanceBand, Long> {

    /**
     * Non-deleted bands in one segment+product scope. {@code productKey} is the product external id,
     * or the empty string for segment-wide bands (mirrors the COALESCE in the V14 exclusion constraint,
     * and avoids null-typed bind parameters).
     */
    @Query("""
            select b from GuidanceBand b
            where b.deleted = false
              and b.segment = :segment
              and coalesce(b.productExternalId, '') = :productKey
            """)
    List<GuidanceBand> findLiveByScope(@Param("segment") CustomerSegment segment,
                                       @Param("productKey") String productKey);

    /**
     * Bands that could satisfy a lookup: the product-specific ones for {@code productKey} plus the
     * segment-wide ones, whose volume range contains {@code volume} and whose effective window contains
     * {@code asOf}. Precedence among the candidates is decided by the service.
     */
    @Query("""
            select b from GuidanceBand b
            where b.deleted = false
              and b.segment = :segment
              and (b.productExternalId is null or b.productExternalId = :productKey)
              and b.volumeFrom <= :volume
              and (b.volumeTo is null or b.volumeTo > :volume)
              and b.effectiveFrom <= :asOf
              and (b.effectiveTo is null or b.effectiveTo >= :asOf)
            """)
    List<GuidanceBand> findCandidates(@Param("segment") CustomerSegment segment,
                                      @Param("productKey") String productKey,
                                      @Param("volume") BigDecimal volume,
                                      @Param("asOf") LocalDate asOf);
}
