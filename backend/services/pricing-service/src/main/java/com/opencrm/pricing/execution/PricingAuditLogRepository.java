package com.opencrm.pricing.execution;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * Repository for PricingAuditLog entity.
 */
@Repository
public interface PricingAuditLogRepository extends JpaRepository<PricingAuditLog, Long> {

    /**
     * Find audit logs by quote external ID, ordered by execution time descending.
     */
    List<PricingAuditLog> findByQuoteExternalIdOrderByExecutedAtDesc(String quoteExternalId);

    /**
     * The most recent 20 cost-basis executions of a quote, newest first: the bounded candidate set for margin replay
     * (review finding m2). Every execution writes {@code waterfall_trace}, but only cost-basis executions write the
     * wrapper that starts with the prefix {@code {"margin":} (see {@code MarginStage.TRACE_PREFIX}), so the rest,
     * placeholder rows included, are skipped in SQL and cannot fill the window.
     */
    List<PricingAuditLog> findTop20ByQuoteExternalIdAndWaterfallTraceStartingWithOrderByExecutedAtDescIdDesc(
            String quoteExternalId, String tracePrefix);

    /**
     * Find audit logs by customer external ID, ordered by execution time descending.
     */
    List<PricingAuditLog> findByCustomerExternalIdOrderByExecutedAtDesc(String customerExternalId);

    /**
     * Count audit logs by rule set ID.
     */
    long countByRuleSetId(Long ruleSetId);

    /**
     * Count audit logs by rule set ID executed after a timestamp.
     */
    long countByRuleSetIdAndExecutedAtGreaterThanEqual(Long ruleSetId, Instant executedAt);
}
