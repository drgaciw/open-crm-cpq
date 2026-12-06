package com.opencrm.contract.obligation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every finder the service uses is tenant-scoped. */
@Repository
public interface ObligationRepository extends JpaRepository<Obligation, UUID> {

    List<Obligation> findByTenantIdAndContractIdOrderByCreatedAtAscIdAsc(UUID tenantId, UUID contractId);

    /** Row lock, so concurrent fulfilments serialise and only the first sees {@code OPEN}. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Obligation o where o.id = :id and o.tenantId = :tenantId")
    Optional<Obligation> findForUpdate(@Param("id") UUID id, @Param("tenantId") UUID tenantId);
}
