package com.opencrm.document.repository;

import com.opencrm.document.domain.DocumentRendition;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface DocumentRenditionRepository extends JpaRepository<DocumentRendition, Long> {
    Optional<DocumentRendition> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);

    /** Holds the rendition row until the transaction ends, so renders of one rendition run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from DocumentRendition r where r.id = :id and r.tenantId = :tenantId and r.deleted = false")
    Optional<DocumentRendition> lockByIdAndTenantId(@Param("id") Long id, @Param("tenantId") String tenantId);
}
