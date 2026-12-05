package com.opencrm.document.repository;

import com.opencrm.document.domain.RenditionFile;
import com.opencrm.document.domain.RenditionFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Every finder is tenant-scoped. */
public interface RenditionFileRepository extends JpaRepository<RenditionFile, Long> {
    Optional<RenditionFile> findByIdAndRenditionIdAndTenantId(Long id, Long renditionId, String tenantId);

    List<RenditionFile> findByRenditionIdAndTenantIdOrderByIdAsc(Long renditionId, String tenantId);

    Optional<RenditionFile> findByRenditionIdAndTenantIdAndQuoteVersionAndLocaleAndFormat(
            Long renditionId, String tenantId, int quoteVersion, String locale, RenditionFormat format);
}
