package com.opencrm.pricing.ratetier;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface RateTierScheduleRepository extends JpaRepository<RateTierSchedule, Long> {

    Optional<RateTierSchedule> findByUuidAndTenantIdAndDeletedFalse(String uuid, String tenantId);

    @Query("""
            SELECT s FROM RateTierSchedule s
            WHERE s.deleted = false
              AND s.tenantId = :tenantId
              AND s.productExternalId = :productExternalId
              AND s.metricCode = :metricCode
              AND s.currencyCode = :currencyCode
            """)
    List<RateTierSchedule> findLiveByKey(
            @Param("tenantId") String tenantId,
            @Param("productExternalId") String productExternalId,
            @Param("metricCode") String metricCode,
            @Param("currencyCode") String currencyCode);

    @Query("""
            SELECT s FROM RateTierSchedule s
            WHERE s.deleted = false
              AND s.tenantId = :tenantId
              AND s.productExternalId = :productExternalId
              AND s.metricCode = :metricCode
              AND s.currencyCode = :currencyCode
              AND s.validFrom <= :asOf
              AND (s.validTo IS NULL OR s.validTo >= :asOf)
            """)
    Optional<RateTierSchedule> findEffective(
            @Param("tenantId") String tenantId,
            @Param("productExternalId") String productExternalId,
            @Param("metricCode") String metricCode,
            @Param("currencyCode") String currencyCode,
            @Param("asOf") LocalDate asOf);
}
