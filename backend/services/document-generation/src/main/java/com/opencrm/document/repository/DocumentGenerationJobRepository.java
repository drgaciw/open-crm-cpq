package com.opencrm.document.repository;

import com.opencrm.document.domain.DocumentGenerationJob;
import com.opencrm.document.domain.JobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DocumentGenerationJobRepository extends JpaRepository<DocumentGenerationJob, Long> {
    
    boolean existsByIdempotencyKey(String idempotencyKey);

    Optional<DocumentGenerationJob> findByIdAndTenantId(Long id, String tenantId);

    List<DocumentGenerationJob> findByStatusAndTenantId(JobStatus status, String tenantId);

    List<DocumentGenerationJob> findByQuoteIdAndTenantId(String quoteId, String tenantId);
}
