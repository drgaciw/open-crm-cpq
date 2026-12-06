package com.opencrm.quote.dealroom;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DealRoomActivityRepository extends JpaRepository<DealRoomActivity, Long> {

    Page<DealRoomActivity> findByQuoteIdOrderByOccurredAtDescIdDesc(Long quoteId, Pageable pageable);
}
