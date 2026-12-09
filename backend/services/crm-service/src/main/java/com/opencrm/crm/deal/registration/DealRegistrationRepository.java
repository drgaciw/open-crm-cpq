package com.opencrm.crm.deal.registration;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tenant-scoped persistence for {@link DealRegistration} (DRG-498 / BC-16-03).
 */
public interface DealRegistrationRepository extends JpaRepository<DealRegistration, UUID> {

    Optional<DealRegistration> findByIdAndTenantIdAndDeletedFalse(UUID id, String tenantId);

    List<DealRegistration> findByTenantIdAndAccountIdAndDeletedFalseAndStatusInOrderByRegisteredAtAscIdAsc(
            String tenantId,
            Long accountId,
            Collection<DealRegistrationStatus> statuses);

    @Query("""
            SELECT r FROM DealRegistration r
            WHERE r.tenantId = :tenantId
              AND r.deleted = false
              AND (:accountId IS NULL OR r.accountId = :accountId)
              AND (:status IS NULL OR r.status = :status)
            ORDER BY r.registeredAt DESC, r.id DESC
            """)
    List<DealRegistration> findScoped(
            @Param("tenantId") String tenantId,
            @Param("accountId") Long accountId,
            @Param("status") DealRegistrationStatus status);
}
