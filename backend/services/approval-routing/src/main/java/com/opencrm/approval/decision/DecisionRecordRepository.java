package com.opencrm.approval.decision;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/** DRG-310 / BC-20-02. Decision records, append-only. */
@Repository
public interface DecisionRecordRepository extends JpaRepository<DecisionRecord, Long> {

    /** Natural-key backstop for redelivered events without an {@code eventId}: one record per approval verdict. */
    boolean existsByApprovalRequestIdAndVerdict(Long approvalRequestId, DecisionVerdict verdict);

    /** Every decision on a quote's event chain, oldest first. */
    List<DecisionRecord> findByCorrelationIdOrderByDecidedAtAscIdAsc(String correlationId);

    /** Every decision on a quote, oldest first. */
    List<DecisionRecord> findByQuoteIdOrderByDecidedAtAscIdAsc(String quoteId);
}
