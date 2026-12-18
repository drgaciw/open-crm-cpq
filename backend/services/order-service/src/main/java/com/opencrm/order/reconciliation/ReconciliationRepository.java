package com.opencrm.order.reconciliation;

import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.StoredReconciliationEvent;

import java.util.List;

/**
 * Persistence contract for the immutable {@code orders.reconciliation_events} ledger (DRG-1062 / Pricing N6).
 */
public interface ReconciliationRepository {

    /**
     * Inserts a reconciliation event if {@code (tenantId, reconciliationKey, eventId)} does not already exist.
     *
     * @return {@code true} if the event was newly persisted; {@code false} if it was deduplicated as an already-seen event.
     */
    boolean insertEventIfAbsent(StoredReconciliationEvent event);

    /**
     * Returns all persisted events for {@code (tenantId, reconciliationKey)} sorted deterministically by {@code event_id ASC}.
     */
    List<StoredReconciliationEvent> findEventsByKey(String tenantId, String reconciliationKey);
}
