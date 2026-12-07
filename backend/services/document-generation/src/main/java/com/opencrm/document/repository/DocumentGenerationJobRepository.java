package com.opencrm.document.repository;

import com.opencrm.document.domain.DocumentGenerationJob;
import com.opencrm.document.domain.JobStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DocumentGenerationJobRepository extends JpaRepository<DocumentGenerationJob, Long> {
    
    boolean existsByIdempotencyKey(String idempotencyKey);

    Optional<DocumentGenerationJob> findByIdAndTenantId(Long id, String tenantId);

    List<DocumentGenerationJob> findByStatusAndTenantId(JobStatus status, String tenantId);

    List<DocumentGenerationJob> findByQuoteIdAndTenantId(String quoteId, String tenantId);
}
