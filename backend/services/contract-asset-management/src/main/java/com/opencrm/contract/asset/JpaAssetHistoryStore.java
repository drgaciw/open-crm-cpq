package com.opencrm.contract.asset;

import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;

@Repository
public class JpaAssetHistoryStore implements AssetHistoryStore {

    /** Most ids bound into one {@code IN} list. PostgreSQL rejects more than 65,535 bind parameters. */
    static final int ID_BATCH_SIZE = 1_000;

    private static final Comparator<AssetHistoryEntry> QUERY_ORDER =
            Comparator.comparing((AssetHistoryEntry entry) -> entry.getEffectiveDate())
                    .thenComparingLong(entry -> entry.getAppliedOrder());

    private final AssetHistoryRepository history;

    public JpaAssetHistoryStore(AssetHistoryRepository history) {
        this.history = history;
    }

    @Override
    public boolean append(AssetHistoryEntry row) {
        if (history.existsByEventId(row.getEventId())) {
            return false;
        }
        row.setAppliedOrder(history.maxAppliedOrder() + 1);
        history.save(row);
        return true;
    }

    @Override
    public List<AssetHistoryEntry> findByAssetId(String assetId) {
        return history.findByAssetIdOrderByEffectiveDateAscAppliedOrderAsc(assetId);
    }

    @Override
    public List<AssetHistoryEntry> findByAccountId(String accountId) {
        return history.findByAccountIdOrderByEffectiveDateAscAppliedOrderAsc(accountId);
    }

    @Override
    public List<AssetHistoryEntry> findByAccountIdAndAssetIdIn(String accountId, Collection<String> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return List.of();
        }
        return inBatches(assetIds, batch -> history.findByAccountIdAndAssetIdIn(accountId, batch));
    }

    @Override
    public List<AssetHistoryEntry> findByEventType(AssetHistoryKind eventType) {
        return history.findByEventTypeOrderByEffectiveDateAscAppliedOrderAsc(eventType);
    }

    @Override
    public List<AssetHistoryEntry> findByEventTypeAndAssetIdIn(AssetHistoryKind eventType, Collection<String> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return List.of();
        }
        return inBatches(assetIds, batch -> history.findByEventTypeAndAssetIdIn(eventType, batch));
    }

    /**
     * Runs one query per batch of at most {@link #ID_BATCH_SIZE} distinct ids and merges the rows
     * in the single-query order: effective date, then applied order. Batches are disjoint, so no row repeats.
     */
    private static List<AssetHistoryEntry> inBatches(Collection<String> assetIds,
                                                     Function<List<String>, List<AssetHistoryEntry>> query) {
        List<String> distinct = new ArrayList<>(new LinkedHashSet<>(assetIds));
        if (distinct.size() <= ID_BATCH_SIZE) {
            return query.apply(distinct);
        }
        List<AssetHistoryEntry> rows = new ArrayList<>();
        for (int from = 0; from < distinct.size(); from += ID_BATCH_SIZE) {
            rows.addAll(query.apply(distinct.subList(from, Math.min(from + ID_BATCH_SIZE, distinct.size()))));
        }
        rows.sort(QUERY_ORDER);
        return rows;
    }

    @Override
    public void clear() {
        history.deleteAllInBatch();
    }
}
