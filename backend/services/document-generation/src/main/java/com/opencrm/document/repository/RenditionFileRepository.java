package com.opencrm.document.repository;

import com.opencrm.document.domain.RenditionFile;
import com.opencrm.document.domain.RenditionFormat;
import com.opencrm.document.dto.RenderedFileDto;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every finder is tenant-scoped. */
public interface RenditionFileRepository extends JpaRepository<RenditionFile, Long> {
    Optional<RenditionFile> findByIdAndRenditionIdAndTenantId(Long id, Long renditionId, String tenantId);

    /** Metadata only: neither the stored bytes nor the snapshot is read. */
    @Query("""
            select new com.opencrm.document.dto.RenderedFileDto(f.id, f.renditionId, f.quoteId, f.quoteVersion,
                f.locale, f.format, f.sha256, f.sizeBytes, f.snapshotSource, f.renderedBy, f.renderedAt)
            from RenditionFile f
            where f.renditionId = :renditionId and f.tenantId = :tenantId
            order by f.id""")
    List<RenderedFileDto> findMetadata(@Param("renditionId") Long renditionId, @Param("tenantId") String tenantId);

    Optional<RenditionFile> findByRenditionIdAndTenantIdAndQuoteVersionAndLocaleAndFormat(
            Long renditionId, String tenantId, int quoteVersion, String locale, RenditionFormat format);
}
