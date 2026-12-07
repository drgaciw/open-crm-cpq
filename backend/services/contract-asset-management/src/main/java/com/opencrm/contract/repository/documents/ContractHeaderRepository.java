package com.opencrm.contract.repository.documents;

import com.opencrm.contract.domain.documents.ContractHeader;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ContractHeaderRepository extends JpaRepository<ContractHeader, UUID> {

    Optional<ContractHeader> findByTenantIdAndContractNumber(UUID tenantId, String contractNumber);
}
