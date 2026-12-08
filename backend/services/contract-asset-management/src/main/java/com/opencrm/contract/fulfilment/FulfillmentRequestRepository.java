package com.opencrm.contract.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Repository for durable DRG-578 {@link FulfillmentRequest} evidence rows. */
public interface FulfillmentRequestRepository extends JpaRepository<FulfillmentRequest, UUID> {

    Optional<FulfillmentRequest> findByTenantIdAndDocumentIdAndUnitNoAndOperation(
            UUID tenantId, UUID documentId, int unitNo, FulfillmentOperation operation);

    List<FulfillmentRequest> findByTenantIdAndDocumentIdOrderByDependencyOrderAscUnitNoAsc(
            UUID tenantId, UUID documentId);
}
