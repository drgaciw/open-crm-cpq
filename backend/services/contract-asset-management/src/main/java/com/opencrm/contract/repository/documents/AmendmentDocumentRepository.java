package com.opencrm.contract.repository.documents;

import com.opencrm.contract.domain.documents.AmendmentDocument;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AmendmentDocumentRepository extends JpaRepository<AmendmentDocument, UUID> {

    Optional<AmendmentDocument> findByTenantIdAndLifecycleChangeId(UUID tenantId, UUID lifecycleChangeId);
}
