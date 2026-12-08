package com.opencrm.contract.renewalsettings;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ContractRenewalSettingsRepository extends JpaRepository<ContractRenewalSettings, UUID> {

    Optional<ContractRenewalSettings> findByTenantIdAndContractId(UUID tenantId, UUID contractId);
}
