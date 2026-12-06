package com.opencrm.quote.version;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** DRG-450. Append and read only: deliberately not a {@code JpaRepository}, so there is no delete to call. */
public interface QuoteVersionRepository extends Repository<QuoteVersion, Long> {

    QuoteVersion save(QuoteVersion version);

    List<QuoteVersion> findByQuoteIdOrderByVersionNumberAsc(Long quoteId);

    Optional<QuoteVersion> findByQuoteIdAndVersionNumber(Long quoteId, int versionNumber);

    /** Highest frozen version number of the quote, or 0. Revisions hold the quote row lock while they read it. */
    @Query("select coalesce(max(v.versionNumber), 0) from QuoteVersion v where v.quoteId = :quoteId")
    int findMaxVersionNumber(@Param("quoteId") Long quoteId);
}
