package com.opencrm.contract.repository.documents;

import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AmendmentDocumentLineRepository extends JpaRepository<AmendmentDocumentLine, UUID> {
}
