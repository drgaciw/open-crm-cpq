package com.opencrm.pricing.rebate;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RebateProgramRepository extends JpaRepository<RebateProgram, UUID> {

    Optional<RebateProgram> findByIdAndTenantId(UUID id, String tenantId);

    Optional<RebateProgram> findByTenantIdAndProgramCode(String tenantId, String programCode);

    List<RebateProgram> findByTenantIdOrderByCreatedAtDesc(String tenantId);

    List<RebateProgram> findByTenantIdAndPartnerIdOrderByCreatedAtDesc(String tenantId, String partnerId);

    List<RebateProgram> findByTenantIdAndPartnerIdAndCurrency(String tenantId, String partnerId, String currency);
}
