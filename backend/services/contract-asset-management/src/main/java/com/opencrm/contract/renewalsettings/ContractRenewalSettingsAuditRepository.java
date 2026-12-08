package com.opencrm.contract.renewalsettings;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ContractRenewalSettingsAuditRepository extends JpaRepository<ContractRenewalSettingsAudit, UUID> {

    List<ContractRenewalSettingsAudit> findByTenantIdAndContractIdOrderByCreatedAtAscIdAsc(
            UUID tenantId, UUID contractId);
}
