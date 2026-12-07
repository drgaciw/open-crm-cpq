package com.opencrm.approval.repository;

import com.opencrm.approval.domain.ApprovalTimelineEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ApprovalTimelineRepository extends JpaRepository<ApprovalTimelineEntry, Long> {

    List<ApprovalTimelineEntry> findByQuoteIdAndDeletedFalseOrderByOccurredAtAscIdAsc(String quoteId);

    List<ApprovalTimelineEntry> findByApprovalRequestIdAndDeletedFalseOrderByOccurredAtAscIdAsc(Long approvalRequestId);
}
