package com.opencrm.pricing.procedure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PricingProcedureRepository extends JpaRepository<PricingProcedure, Long> {

    @Query("select coalesce(max(p.versionNumber), 0) from PricingProcedure p where p.procedureKey = :key")
    int highestVersion(@Param("key") String key);

    Optional<PricingProcedure> findByProcedureKeyAndVersionNumberAndDeletedFalse(String procedureKey, int versionNumber);

    Optional<PricingProcedure> findFirstByProcedureKeyAndStatusAndDeletedFalseOrderByVersionNumberDesc(
            String procedureKey, ProcedureStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PricingProcedure p "
            + "where p.procedureKey = :key and p.versionNumber = :version and p.deleted = false")
    Optional<PricingProcedure> findForRelease(@Param("key") String key, @Param("version") int version);
}
