package com.opencrm.quote.history;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface QuoteStatusHistoryRepository extends JpaRepository<QuoteStatusHistory, Long> {

    List<QuoteStatusHistory> findByQuoteIdOrderByChangedAtDesc(Long quoteId);
}
