package com.opencrm.pricing.managed;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Tenant-scoped persistence for immutable policy revisions. */
interface ManagedPolicyStore {

    ManagedPolicyRow createDraft(String tenantId, String author, String policyKey, PolicyDefinition definition,
                                 String digest);

    Optional<ManagedPolicyRow> find(String tenantId, long id);

    List<ManagedPolicyRow> history(String tenantId);

    /**
     * Compare-and-set one status. {@code approver} is written only when non-null; a null leaves the stored approver.
     * Empty when the row, tenant, status, or digest did not match.
     */
    Optional<ManagedPolicyRow> transition(String tenantId, long id, String expectedStatus, String nextStatus,
                                          String digest, String approver);

    List<ManagedPolicyRow> published(String tenantId);

    // Called under the tenant lock. Only the latest successful author comparison can release a draft.
    record Comparison(String token, String baseline, java.time.Instant completedAt) {}

    void saveComparison(ManagedPolicyRow revision, Comparison comparison);

    Optional<Comparison> comparison(ManagedPolicyRow revision);

    /** Runs {@code work} with exclusive access to one tenant, including overlapping policy families. */
    <T> T locked(String tenantId, String policyKey, Supplier<T> work);
}
