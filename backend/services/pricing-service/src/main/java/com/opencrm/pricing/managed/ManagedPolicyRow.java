package com.opencrm.pricing.managed;

/** Stored revision. Definition, digest, author, key, and version never change after insert. */
record ManagedPolicyRow(
        long id,
        String tenantId,
        String policyKey,
        int version,
        String status,
        PolicyDefinition definition,
        String digest,
        String author,
        String approver) {

    ManagedPolicyRow withStatus(String nextStatus, String nextApprover) {
        return new ManagedPolicyRow(id, tenantId, policyKey, version, nextStatus, definition, digest, author,
                nextApprover);
    }
}
