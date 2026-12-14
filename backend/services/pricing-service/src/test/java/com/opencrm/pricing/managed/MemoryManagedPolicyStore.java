package com.opencrm.pricing.managed;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** Single-monitor stand-in for the JDBC store. The production store locks one tenant. */
final class MemoryManagedPolicyStore implements ManagedPolicyStore {

    private final Map<Long, Comparison> comparisons = new LinkedHashMap<>();

    @Override
    public synchronized void saveComparison(ManagedPolicyRow revision, Comparison comparison) {
        comparisons.put(revision.id(), comparison);
    }

    @Override
    public synchronized Optional<Comparison> comparison(ManagedPolicyRow revision) {
        return Optional.ofNullable(comparisons.get(revision.id()));
    }

    private final AtomicLong ids = new AtomicLong(1);
    private final Map<Long, ManagedPolicyRow> rows = new LinkedHashMap<>();

    @Override
    public synchronized ManagedPolicyRow createDraft(String tenantId, String author, String policyKey,
                                                     PolicyDefinition definition, String digest) {
        return locked(tenantId, policyKey, () -> insert(tenantId, author, policyKey, definition, digest));
    }

    @Override
    public synchronized Optional<ManagedPolicyRow> find(String tenantId, long id) {
        ManagedPolicyRow row = rows.get(id);
        if (row == null || !row.tenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(row);
    }

    @Override
    public synchronized List<ManagedPolicyRow> history(String tenantId) {
        return rows.values().stream()
                .filter(row -> row.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(ManagedPolicyRow::policyKey)
                        .thenComparing(Comparator.comparingInt(ManagedPolicyRow::version).reversed()))
                .toList();
    }

    @Override
    public synchronized Optional<ManagedPolicyRow> transition(String tenantId, long id, String expectedStatus,
                                                              String nextStatus, String digest, String approver) {
        ManagedPolicyRow row = rows.get(id);
        if (row == null || !row.tenantId().equals(tenantId) || !row.status().equals(expectedStatus)
                || !row.digest().equals(digest)) {
            return Optional.empty();
        }
        ManagedPolicyRow updated = row.withStatus(nextStatus, approver == null ? row.approver() : approver);
        rows.put(id, updated);
        return Optional.of(updated);
    }

    @Override
    public synchronized List<ManagedPolicyRow> published(String tenantId) {
        List<ManagedPolicyRow> published = new ArrayList<>();
        for (ManagedPolicyRow row : rows.values()) {
            if (row.tenantId().equals(tenantId) && "PUBLISHED".equals(row.status())) {
                published.add(row);
            }
        }
        return List.copyOf(published);
    }

    @Override
    public synchronized <T> T locked(String tenantId, String policyKey, Supplier<T> work) {
        return work.get();
    }

    /** Test seam for a published row that bypasses the publish guard, so resolve can see a tie. */
    synchronized void forcePublished(ManagedPolicyRow row) {
        rows.put(row.id(), row);
    }

    private ManagedPolicyRow insert(String tenantId, String author, String policyKey,
                                    PolicyDefinition definition, String digest) {
        int version = rows.values().stream()
                .filter(row -> row.tenantId().equals(tenantId) && row.policyKey().equals(policyKey))
                .mapToInt(ManagedPolicyRow::version)
                .max()
                .orElse(0) + 1;
        long id = ids.getAndIncrement();
        ManagedPolicyRow created = new ManagedPolicyRow(
                id, tenantId, policyKey, version, "DRAFT", definition, digest, author, null);
        rows.put(id, created);
        for (ManagedPolicyRow row : List.copyOf(rows.values())) {
            if (row.tenantId().equals(tenantId) && row.policyKey().equals(policyKey) && row.id() != id
                    && ("SUBMITTED".equals(row.status()) || "APPROVED".equals(row.status()))) {
                rows.put(row.id(), row.withStatus("SUPERSEDED", row.approver()));
            }
        }
        return created;
    }
}
