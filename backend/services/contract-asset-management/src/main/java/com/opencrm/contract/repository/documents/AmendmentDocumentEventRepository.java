package com.opencrm.contract.repository.documents;

import com.opencrm.contract.domain.documents.AmendmentDocumentEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AmendmentDocumentEventRepository extends JpaRepository<AmendmentDocumentEvent, UUID> {
}
