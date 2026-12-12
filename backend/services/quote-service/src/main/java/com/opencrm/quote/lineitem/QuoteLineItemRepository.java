package com.opencrm.quote.lineitem;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface QuoteLineItemRepository extends JpaRepository<QuoteLineItem, Long> {

    Optional<QuoteLineItem> findByIdAndDeletedFalse(Long id);

    /** DRG-956. Provenance read: the quote line a subscription line was sold from, removed or not. */
    Optional<QuoteLineItem> findByUuid(String uuid);

    List<QuoteLineItem> findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(Long quoteId);

    List<QuoteLineItem> findByQuoteIdInAndDeletedFalseOrderByQuoteIdAscSortOrderAsc(Collection<Long> quoteIds);

    /**
     * DRG-448. Highest line number ever assigned on the quote, removed (soft-deleted) lines included, or 0. Callers
     * hold the quote row lock, so the next number is this plus one and is never reused.
     */
    @Query("select coalesce(max(l.lineNumber), 0) from QuoteLineItem l where l.quote.id = :quoteId")
    int findMaxLineNumberIncludingRemoved(@Param("quoteId") Long quoteId);
}
