package com.opencrm.contract.repository.documents;

import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.DocumentKind;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface AmendmentDocumentRepository extends JpaRepository<AmendmentDocument, UUID> {

    Optional<AmendmentDocument> findByTenantIdAndLifecycleChangeId(UUID tenantId, UUID lifecycleChangeId);

    @Query("""
            SELECT DISTINCT d.contractId FROM AmendmentDocument d
            WHERE d.tenantId = :tenantId
              AND d.contractId IN :contractIds
              AND d.documentKind = :kind
              AND d.deleted = false
              AND d.status NOT IN :terminalStatuses
              AND d.supersededByDocumentId IS NULL
              AND (d.expiresAt IS NULL OR d.expiresAt > :now)
            """)
    Set<UUID> findContractIdsWithOpenDocuments(
            @Param("tenantId") UUID tenantId,
            @Param("contractIds") Collection<UUID> contractIds,
            @Param("kind") DocumentKind kind,
            @Param("terminalStatuses") Collection<AmendmentDocumentStatus> terminalStatuses,
            @Param("now") Instant now);

    @Query("""
            SELECT CASE WHEN COUNT(d) > 0 THEN true ELSE false END FROM AmendmentDocument d
            WHERE d.tenantId = :tenantId
              AND d.contractId = :contractId
              AND d.documentKind = :kind
              AND d.deleted = false
              AND d.status NOT IN :terminalStatuses
              AND d.supersededByDocumentId IS NULL
              AND (d.expiresAt IS NULL OR d.expiresAt > :now)
            """)
    boolean existsOpenDocument(
            @Param("tenantId") UUID tenantId,
            @Param("contractId") UUID contractId,
            @Param("kind") DocumentKind kind,
            @Param("terminalStatuses") Collection<AmendmentDocumentStatus> terminalStatuses,
            @Param("now") Instant now);
}
