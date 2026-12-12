package com.opencrm.pricing.rebate;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RebateAccrualRepository extends JpaRepository<RebateAccrual, UUID> {

    Optional<RebateAccrual> findByTenantIdAndProgramIdAndIdempotencyKey(
            String tenantId, UUID programId, String idempotencyKey);

    List<RebateAccrual> findByTenantIdAndPartnerIdOrderByAccruedAtAsc(String tenantId, String partnerId);
}
