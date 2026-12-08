package com.opencrm.contract.repository.documents;

import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.TermModel;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ContractHeaderRepository extends JpaRepository<ContractHeader, UUID> {

    Optional<ContractHeader> findByTenantIdAndContractNumber(UUID tenantId, String contractNumber);

    Optional<ContractHeader> findByIdAndTenantId(UUID id, UUID tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ContractHeader c WHERE c.id = :id AND c.tenantId = :tenantId")
    Optional<ContractHeader> findByIdAndTenantIdForUpdate(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    @Query("""
            SELECT c FROM ContractHeader c
            WHERE c.tenantId = :tenantId
              AND c.status = :status
              AND c.termModel <> :excludedTermModel
              AND c.endDate IS NOT NULL
              AND c.endDate BETWEEN :windowStart AND :windowEnd
            ORDER BY c.endDate ASC, c.contractNumber ASC, c.id ASC
            """)
    List<ContractHeader> findRenewalCandidatesInWindow(
            @Param("tenantId") UUID tenantId,
            @Param("status") ContractStatus status,
            @Param("excludedTermModel") TermModel excludedTermModel,
            @Param("windowStart") LocalDate windowStart,
            @Param("windowEnd") LocalDate windowEnd);

    List<ContractHeader> findByTenantIdAndPriorContractId(UUID tenantId, UUID priorContractId);

    List<ContractHeader> findByTenantIdAndCustomerAccountIdAndPrecedenceFlagTrue(
            UUID tenantId, UUID customerAccountId);
}
